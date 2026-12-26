package com.shiponce.tools

import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.util.Base64
import kotlin.test.*

class TunnelFileTest {
    private val id = "00000000-0000-4000-8000-000000000001"
    private val encoded = Base64.getEncoder().encodeToString(ByteArray(32))
    private val token = Base64.getEncoder().encodeToString(
        """{"a":"${"0".repeat(32)}","t":"$id","s":"$encoded"}""".toByteArray()
    )
    private val export = "Tunnel ID: $id\r\nSetup: cloudflared.exe service install $token"

    @Test fun parsesExportsAndPlainTokensWithoutExecutingCommands() {
        assertEquals(token, tunnelToken("\uFEFF$export\r\n"))
        assertEquals(token, tunnelToken("$token\n"))
        for (bad in listOf(export.replace(id, id.dropLast(1)+"2"), "$export --flag", "$export\n$token",
            "other.exe service install $token", "a".repeat(8200), "e30=", "")) {
            assertFails { tunnelToken(bad) }
        }
    }

    @Test fun preparationRequiresPosixAndNeverOverwritesAnExistingFile() {
        val directory = Files.createTempDirectory("shiponce-tunnel-test")
        val input = directory.resolve("export.txt")
        val output = directory.resolve("connector.token")
        val args = listOf(input.toString(), "--prepare", output.toString())
        try {
            Files.writeString(input, export)
            if (Files.getFileStore(directory).supportsFileAttributeView("posix")) {
                checkTunnelFile(args)
                assertEquals(token, Files.readString(output))
                assertEquals("r--------", PosixFilePermissions.toString(Files.getPosixFilePermissions(output)))
            } else {
                assertFails { checkTunnelFile(args) }
                assertFalse(Files.exists(output))
                Files.writeString(output, "existing")
            }
            val original = Files.readString(output)
            assertFails { checkTunnelFile(args) }
            assertEquals(original, Files.readString(output))
        } finally {
            Files.deleteIfExists(output)
            Files.deleteIfExists(input)
            Files.deleteIfExists(directory)
        }
    }
}
