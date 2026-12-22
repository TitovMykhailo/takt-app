package app.takt.platform

/**
 * The Takt Cloud session in the browser: the site's own storage, which only this site (the Takt server's address)
 * can read. A browser has no keychain for web pages; signing out removes it.
 */
object WebSecrets : SecretStore {
    override fun read(name: String): String? = lsGet("takt." + name)
    override fun write(name: String, value: String?) { if (value == null) lsRemove("takt." + name) else lsSet("takt." + name, value) }
}

private fun lsGet(key: String): String? = js("{ try { return localStorage.getItem(key); } catch (e) { return null; } }")
private fun lsSet(key: String, value: String): Unit = js("{ try { localStorage.setItem(key, value); } catch (e) {} }")
private fun lsRemove(key: String): Unit = js("{ try { localStorage.removeItem(key); } catch (e) {} }")
