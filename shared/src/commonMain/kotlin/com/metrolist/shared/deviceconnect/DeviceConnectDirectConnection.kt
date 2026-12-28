package com.metrolist.shared.deviceconnect

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.text.input.TextFieldLineLimits
import androidx.compose.foundation.text.input.TextFieldState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboard
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import com.meld.deviceconnect.encodeConnectionCode
import com.metrolist.shared.generated.resources.Res
import com.metrolist.shared.generated.resources.connect
import com.metrolist.shared.generated.resources.copied
import com.metrolist.shared.generated.resources.device_connect_connection_code
import com.metrolist.shared.generated.resources.device_connect_copy_address
import com.metrolist.shared.generated.resources.device_connect_copy_code
import com.metrolist.shared.generated.resources.device_connect_direct_address
import com.metrolist.shared.generated.resources.device_connect_direct_failed
import com.metrolist.shared.generated.resources.device_connect_direct_hint
import com.metrolist.shared.generated.resources.device_connect_direct_title
import com.metrolist.shared.generated.resources.device_connect_invalid_address
import com.metrolist.shared.ui.utils.setText
import kotlinx.coroutines.launch
import org.jetbrains.compose.resources.stringResource

@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun DeviceConnectDirectConnection(
    state: DeviceConnectManager.State,
    onConnect: (String) -> Unit,
) {
    if (!state.serverRunning) return
    val address = remember { TextFieldState() }
    val input = address.text.toString()
    val endpoint = parseDeviceConnectEndpoint(input)
    val localCodes =
        (state.localAddresses + state.localAddress).distinct().mapNotNull { host ->
            encodeConnectionCode(host, state.serverPort)?.let { code -> code to "$host:${state.serverPort}" }
        }
    val clipboard = LocalClipboard.current
    val scope = rememberCoroutineScope()
    var copied by remember(localCodes) { mutableStateOf<String?>(null) }
    val connecting =
        state.peers.any {
            it.state == DeviceConnectManager.PeerState.CONNECTING || it.state == DeviceConnectManager.PeerState.HANDSHAKING
        }
    val invalid =
        endpoint == null && input.isNotBlank() &&
            (':' in input || input.count { it.isLetterOrDigit() } >= 12)

    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            stringResource(Res.string.device_connect_direct_title),
            style = MaterialTheme.typography.titleMedium,
        )
        if (localCodes.isNotEmpty()) {
            Text(
                stringResource(Res.string.device_connect_connection_code),
                style = MaterialTheme.typography.labelLarge,
            )
            localCodes.forEach { (code, hostAddress) ->
                Column {
                    SelectionContainer {
                        Text(code, style = MaterialTheme.typography.titleMedium, fontFamily = FontFamily.Monospace)
                    }
                    SelectionContainer {
                        Text(hostAddress, style = MaterialTheme.typography.bodyMedium)
                    }
                    FlowRow {
                        TextButton(
                            onClick = {
                                scope.launch {
                                    clipboard.setText(code)
                                    copied = code
                                }
                            },
                        ) {
                            Text(stringResource(if (copied == code) Res.string.copied else Res.string.device_connect_copy_code))
                        }
                        TextButton(
                            onClick = {
                                scope.launch {
                                    clipboard.setText(hostAddress)
                                    copied = hostAddress
                                }
                            },
                        ) {
                            Text(stringResource(if (copied == hostAddress) Res.string.copied else Res.string.device_connect_copy_address))
                        }
                    }
                }
            }
        }
        Text(
            stringResource(Res.string.device_connect_direct_hint, state.serverPort),
            style = MaterialTheme.typography.bodySmall,
        )
        OutlinedTextField(
            state = address,
            label = { Text(stringResource(Res.string.device_connect_direct_address)) },
            lineLimits = TextFieldLineLimits.SingleLine,
            isError = invalid,
            supportingText = if (invalid) {
                { Text(stringResource(Res.string.device_connect_invalid_address)) }
            } else {
                null
            },
            modifier = Modifier.fillMaxWidth(),
        )
        TextButton(
            onClick = { onConnect(input) },
            enabled = endpoint != null && !connecting && state.pairingRequests.isEmpty(),
            shapes = ButtonDefaults.shapes(),
        ) {
            Text(stringResource(Res.string.connect))
        }
        if (state.directConnectionFailed) {
            Text(stringResource(Res.string.device_connect_direct_failed), color = MaterialTheme.colorScheme.error)
        }
    }
}
