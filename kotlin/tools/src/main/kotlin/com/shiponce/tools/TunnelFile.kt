package com.shiponce.tools

import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption
import java.nio.file.attribute.PosixFilePermissions
import java.util.Base64
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject

private const val maxInput = 8192
private const val uuid = "[a-fA-F0-9]{8}-(?:[a-fA-F0-9]{4}-){3}[a-fA-F0-9]{12}"
private val idLine = Regex("""(?i)tunnel[ _-]*id\s*[:=]\s*($uuid)""")
private val installLine = Regex(
    """(?i)(?:[\p{L} _-]{1,40}:\s*)?cloudflared(?:\.exe)?\s+service\s+install\s+([a-z0-9+/]+=*)"""
)

// A dashboard export is data. Never evaluate its install command or print its contents.
internal fun tunnelToken(input: String): String {
    require(input.length in 1..maxInput)
    val lines = input.removePrefix("\uFEFF").lines().map { it.trim() }.filter { it.isNotEmpty() }
    val expected = if (lines.size == 2) requireNotNull(idLine.matchEntire(lines.first())).groupValues[1] else null
    require(lines.size in 1..2)
    val command = installLine.matchEntire(lines.last())
    val token = command?.groupValues?.get(1) ?: lines.last()
    val fields = Json.parseToJsonElement(Base64.getDecoder().decode(token).decodeToString(throwOnInvalidSequence = true)).jsonObject
    require(fields.text("a").matches(Regex("[a-fA-F0-9]{32}")))
    require(fields.text("t").matches(Regex(uuid)))
    require(expected == null || expected.equals(fields.text("t"), ignoreCase = true))
    require(Base64.getDecoder().decode(fields.text("s")).size >= 32)
    return token
}

internal fun checkTunnelFile(args: List<String>) {
    require(args.size == 1 || (args.size == 3 && args[1] == "--prepare"))
    val bytes = if (args[0] == "-") System.`in`.readNBytes(maxInput + 1)
        else Files.newInputStream(Path.of(args[0])).use { it.readNBytes(maxInput + 1) }
    require(bytes.size <= maxInput)
    val text = bytes.decodeToString(throwOnInvalidSequence = true)
    val token = tunnelToken(text)
    println("Tunnel credential format checked offline. Cloudflare connectivity has not been tested.")
    if (args.size == 1) {
        if (text.trim() != token) println("This export needs conversion to a token-only file before use with cloudflared.")
        return
    }
    val path = Path.of(args[2])
    require(path.isAbsolute && path.fileName.toString().endsWith(".token"))
    require(Files.getFileStore(path.parent).supportsFileAttributeView("posix"))
    // Atomically restrict access at creation. Existing files and symlinks always fail.
    val permissions = PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("r--------"))
    FileChannel.open(path, setOf(StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE), permissions).use { out ->
        val buffer = ByteBuffer.wrap(token.toByteArray(Charsets.US_ASCII))
        while (buffer.hasRemaining()) out.write(buffer)
        out.force(true)
    }
    println("Created an owner-readable token file. Check the connector UID before starting Compose.")
}
