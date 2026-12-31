package com.metrolist.desktop.utils

import com.metrolist.desktop.window.jna.structure.windowsBuildNumber

private const val WINDOWS_10_BUILD = 10240

internal fun isDesktopPlatformSupported(
    osName: String = System.getProperty("os.name"),
    windowsBuild: Int = windowsBuildNumber,
): Boolean = !osName.startsWith("Windows", ignoreCase = true) || windowsBuild >= WINDOWS_10_BUILD
