package app.takt.platform

import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions

/**
 * The Takt Cloud session on a computer. A Mac keeps it in the login Keychain (the `security` tool every Mac has);
 * Windows and Linux in a file of the user's own application folder that only this user may read.
 */
class DesktopSecrets(private val dir: File) : SecretStore {
    private val mac = System.getProperty("os.name").startsWith("Mac") && File("/usr/bin/security").canExecute()

    override fun read(name: String): String? = if (mac) keychainRead(name) else file(name).takeIf { it.exists() }?.readText()

    override fun write(name: String, value: String?) {
        if (mac) { keychainWrite(name, value); return }
        val f = file(name)
        if (value == null) { f.delete(); return }
        dir.mkdirs()
        val tmp = File(dir, f.name + ".tmp")
        tmp.writeText(value)
        runCatching { Files.setPosixFilePermissions(tmp.toPath(), PosixFilePermissions.fromString("rw-------")) }
        runCatching { tmp.setReadable(false, false); tmp.setReadable(true, true); tmp.setWritable(false, false); tmp.setWritable(true, true) }
        Files.move(tmp.toPath(), f.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE)
    }

    private fun file(name: String) = File(dir, "secret-" + name.filter { it.isLetterOrDigit() || it == '.' || it == '-' })

    private fun keychainRead(name: String): String? = runCatching {
        val p = ProcessBuilder("/usr/bin/security", "find-generic-password", "-s", "app.takt", "-a", name, "-w").redirectErrorStream(false).start()
        val out = p.inputStream.readBytes().decodeToString().trimEnd('\n')
        if (p.waitFor() == 0) out else null
    }.getOrNull()

    private fun keychainWrite(name: String, value: String?) {
        runCatching { ProcessBuilder("/usr/bin/security", "delete-generic-password", "-s", "app.takt", "-a", name).start().waitFor() }
        // -w with the value on the command line is visible to `ps` for a moment; the session is short-lived and per user.
        if (value != null) ProcessBuilder("/usr/bin/security", "add-generic-password", "-s", "app.takt", "-a", name, "-U", "-w", value).start().waitFor()
    }
}
