package com.meld.deviceconnect

import com.metrolist.shared.deviceconnect.DeviceConnectEndpoint
import com.metrolist.shared.deviceconnect.isDeviceConnectLanHost

// Ten Base32 characters contain an IPv4 address and TCP port. Two checksum characters catch typing errors.
private const val CONNECTION_ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
private const val CHECKSUM_MODULUS = 997L
private const val MAX_ENDPOINT_VALUE = 0xFFFFFFFFFFFFL

internal fun encodeConnectionCode(
    host: String,
    port: Int,
): String? {
    if (!isDeviceConnectLanHost(host) || port !in 1..65535) return null
    val octets = host.split('.').map { it.toIntOrNull() ?: return null }
    if (octets.size != 4) return null
    val ip = octets.fold(0L) { value, octet -> (value shl 8) or octet.toLong() }
    val endpoint = (ip shl 16) or port.toLong()
    return (base32(endpoint, 10) + base32(endpoint % CHECKSUM_MODULUS, 2))
        .chunked(4).joinToString("-")
}

internal fun decodeConnectionCode(input: String): DeviceConnectEndpoint? {
    val digits =
        input.filterNot { it.isWhitespace() || it == '-' }.map { character ->
            val normalized =
                when (val upper = character.uppercaseChar()) {
                    'O' -> '0'
                    'I', 'L' -> '1'
                    else -> upper
                }
            CONNECTION_ALPHABET.indexOf(normalized)
        }
    if (digits.size != 12 || digits.any { it < 0 }) return null
    val endpoint = digits.take(10).fold(0L) { value, digit -> (value shl 5) or digit.toLong() }
    val checksum = (digits[10] shl 5) or digits[11]
    if (endpoint > MAX_ENDPOINT_VALUE || endpoint % CHECKSUM_MODULUS != checksum.toLong()) return null
    val port = (endpoint and 0xFFFF).toInt()
    val host = listOf(40, 32, 24, 16).joinToString(".") { shift -> ((endpoint shr shift) and 0xFF).toString() }
    if (port == 0 || !isDeviceConnectLanHost(host)) return null
    return DeviceConnectEndpoint(host, port)
}

private fun base32(
    value: Long,
    length: Int,
): String =
    buildString(length) {
        for (index in length - 1 downTo 0) {
            append(CONNECTION_ALPHABET[((value shr (index * 5)) and 31).toInt()])
        }
    }
