package com.meld.branding

import android.graphics.Bitmap
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.app_name
import com.metrolist.shared.generated.resources.cancel
import com.metrolist.shared.generated.resources.meld_app_icon_custom
import com.metrolist.shared.generated.resources.meld_custom_icon_apply
import com.metrolist.shared.generated.resources.meld_custom_icon_crop_hint
import com.metrolist.shared.generated.resources.meld_custom_icon_crop_title
import com.metrolist.shared.generated.resources.meld_custom_icon_failed
import com.metrolist.shared.generated.resources.meld_custom_icon_pinned
import com.metrolist.shared.generated.resources.meld_custom_icon_saved
import com.metrolist.shared.settings.Settings
import com.metrolist.shared.ui.icons.MetrolistIcons
import com.metrolist.shared.ui.settings.SettingsChoice
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.getString
import org.jetbrains.compose.resources.stringResource
import kotlin.math.max
import kotlin.math.roundToInt

class CustomAppIconController(
    val choice: SettingsChoice,
    val launchPicker: () -> Unit,
    val clearCustomIcon: () -> Unit,
)

@Composable
fun rememberCustomAppIconController(onApplied: () -> Unit): CustomAppIconController {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var savedBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var pendingCropBitmap by remember { mutableStateOf<Bitmap?>(null) }
    var isApplying by remember { mutableStateOf(false) }

    LaunchedEffect(Unit) {
        if (Settings.shared.appIcon == CUSTOM_APP_ICON_ID) {
            savedBitmap = CustomAppIconManager.loadSavedBitmap(context)
        } else if (CustomAppIconManager.hasSavedIcon(context)) {
            CustomAppIconManager.removeCustomIcon(context)
        }
    }

    val picker =
        rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
            if (uri == null) return@rememberLauncherForActivityResult
            scope.launch {
                CustomAppIconManager
                    .decodeSourceForCrop(context, uri)
                    .onSuccess { decoded ->
                        pendingCropBitmap = decoded
                    }.onFailure {
                        Toast.makeText(context, getString(Res.string.meld_custom_icon_failed), Toast.LENGTH_LONG).show()
                    }
            }
        }

    val cropTarget = pendingCropBitmap
    if (cropTarget != null) {
        CustomIconCropDialog(
            source = cropTarget,
            applying = isApplying,
            onDismiss = {
                if (!isApplying) {
                    pendingCropBitmap = null
                }
            },
            onApply = { zoom, panFractionX, panFractionY ->
                if (isApplying) return@CustomIconCropDialog
                isApplying = true
                scope.launch {
                    CustomAppIconManager
                        .cropAndSave(context, cropTarget, zoom, panFractionX, panFractionY)
                        .onSuccess { cropped ->
                            savedBitmap = cropped
                            pendingCropBitmap = null
                            isApplying = false
                            onApplied()
                            val label = getString(Res.string.app_name)
                            val pinned = CustomAppIconManager.applyShortcut(context, cropped, label)
                            val msg =
                                if (pinned) {
                                    getString(Res.string.meld_custom_icon_pinned)
                                } else {
                                    getString(Res.string.meld_custom_icon_saved)
                                }
                            Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                        }.onFailure {
                            isApplying = false
                            Toast.makeText(context, getString(Res.string.meld_custom_icon_failed), Toast.LENGTH_LONG).show()
                        }
                }
            },
        )
    }

    val customLabel = stringResource(Res.string.meld_app_icon_custom)
    val previewBitmap = savedBitmap
    val choice =
        SettingsChoice(CUSTOM_APP_ICON_ID, customLabel) {
            Box(
                contentAlignment = Alignment.Center,
                modifier =
                    Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(MaterialTheme.colorScheme.secondaryContainer),
            ) {
                if (previewBitmap != null) {
                    Image(
                        bitmap = previewBitmap.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(44.dp),
                    )
                } else {
                    Icon(
                        imageVector = MetrolistIcons.Outlined.Image,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSecondaryContainer,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
        }

    return CustomAppIconController(
        choice = choice,
        launchPicker = {
            picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        },
        clearCustomIcon = {
            savedBitmap = null
            CustomAppIconManager.removeCustomIcon(context)
        },
    )
}

@Composable
private fun CustomIconCropDialog(
    source: Bitmap,
    applying: Boolean,
    onDismiss: () -> Unit,
    onApply: (zoom: Float, panFractionX: Float, panFractionY: Float) -> Unit,
) {
    val imageBitmap = remember(source) { source.asImageBitmap() }
    var zoom by remember(source) { mutableFloatStateOf(1f) }
    var offsetPx by remember(source) { mutableStateOf(Offset.Zero) }
    var viewportPx by remember { mutableFloatStateOf(1f) }

    fun clampOffset(
        candidate: Offset,
        currentZoom: Float,
        v: Float,
    ): Offset {
        if (v <= 1f) return Offset.Zero
        val srcW = source.width.toFloat()
        val srcH = source.height.toFloat()
        val baseScale = max(v / srcW, v / srcH)
        val scale = baseScale * currentZoom
        val maxDx = max(0f, (srcW * scale - v) / 2f)
        val maxDy = max(0f, (srcH * scale - v) / 2f)
        return Offset(
            x = candidate.x.coerceIn(-maxDx, maxDx),
            y = candidate.y.coerceIn(-maxDy, maxDy),
        )
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(Res.string.meld_custom_icon_crop_title)) },
        text = {
            Column(
                verticalArrangement = Arrangement.spacedBy(12.dp),
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    text = stringResource(Res.string.meld_custom_icon_crop_hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )

                val previewShape = RoundedCornerShape(22)
                Box(
                    modifier =
                        Modifier
                            .fillMaxWidth()
                            .aspectRatio(1f)
                            .clip(previewShape)
                            .background(Color.Black)
                            .clipToBounds()
                            .onSizeChanged { size ->
                                val v = size.width.coerceAtLeast(1).toFloat()
                                viewportPx = v
                                offsetPx = clampOffset(offsetPx, zoom, v)
                            }.pointerInput(source) {
                                detectTransformGestures { _, pan, gestureZoom, _ ->
                                    val nextZoom = (zoom * gestureZoom).coerceIn(1f, 4f)
                                    val zoomRatio = nextZoom / zoom
                                    zoom = nextZoom
                                    offsetPx = clampOffset(offsetPx * zoomRatio + pan, nextZoom, viewportPx)
                                }
                            },
                ) {
                    Canvas(modifier = Modifier.fillMaxSize()) {
                        val v = size.minDimension
                        val srcW = source.width.toFloat()
                        val srcH = source.height.toFloat()
                        val baseScale = max(v / srcW, v / srcH)
                        val scale = baseScale * zoom
                        val dispW = srcW * scale
                        val dispH = srcH * scale
                        val left = (v - dispW) / 2f + offsetPx.x
                        val top = (v - dispH) / 2f + offsetPx.y
                        drawImage(
                            image = imageBitmap,
                            dstOffset = IntOffset(left.roundToInt(), top.roundToInt()),
                            dstSize = IntSize(dispW.roundToInt().coerceAtLeast(1), dispH.roundToInt().coerceAtLeast(1)),
                        )
                    }
                    Box(
                        modifier =
                            Modifier
                                .fillMaxSize()
                                .border(2.dp, MaterialTheme.colorScheme.primary.copy(alpha = 0.85f), previewShape),
                    )
                }

                Slider(
                    value = zoom,
                    onValueChange = { nextZoom ->
                        val clamped = nextZoom.coerceIn(1f, 4f)
                        val ratio = clamped / zoom
                        zoom = clamped
                        offsetPx = clampOffset(offsetPx * ratio, clamped, viewportPx)
                    },
                    valueRange = 1f..4f,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        },
        confirmButton = {
            TextButton(
                enabled = !applying,
                onClick = {
                    val v = viewportPx.coerceAtLeast(1f)
                    onApply(zoom, offsetPx.x / v, offsetPx.y / v)
                },
            ) {
                Text(stringResource(Res.string.meld_custom_icon_apply))
            }
        },
        dismissButton = {
            TextButton(
                enabled = !applying,
                onClick = onDismiss,
            ) {
                Text(stringResource(Res.string.cancel))
            }
        },
    )
}
