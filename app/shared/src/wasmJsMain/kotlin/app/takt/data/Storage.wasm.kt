@file:OptIn(ExperimentalWasmJsInterop::class)

package app.takt.data

import kotlinx.coroutines.await
import org.khronos.webgl.Int8Array
import org.khronos.webgl.get
import org.khronos.webgl.set
import kotlin.js.Promise

/** Browser: IndexedDB database `TaktApp`, store `kv`: the document under `calendar`, files under `blob:<id>`. */
actual fun createPlatformStorage(): PlatformStorage =
    PlatformStorage(IdbDocumentStore(), IdbBlobStore(), "Данные хранятся только в этом браузере на этом устройстве.")

private fun idbGetText(key: String): Promise<JsString?> = js("""
  new Promise((resolve, reject) => {
    const r = indexedDB.open('TaktApp', 1);
    r.onupgradeneeded = () => r.result.createObjectStore('kv');
    r.onerror = () => reject(r.error);
    r.onsuccess = () => {
      const db = r.result;
      const q = db.transaction('kv').objectStore('kv').get(key);
      q.onsuccess = () => { db.close(); resolve(q.result == null ? null : String(q.result)); };
      q.onerror = () => { db.close(); reject(q.error); };
    };
  })
""")

/** The prototype's record (database `TaktCalendarUI`), read once so its events migrate into the app. */
private fun legacyPrototypeJson(): Promise<JsString?> = js("""
  new Promise((resolve) => {
    if (!indexedDB.databases) { resolve(null); return; }
    indexedDB.databases().then(list => {
      if (!list.some(d => d.name === 'TaktCalendarUI')) { resolve(null); return; }
      const r = indexedDB.open('TaktCalendarUI');
      r.onerror = () => resolve(null);
      r.onsuccess = () => {
        const db = r.result;
        try {
          const q = db.transaction('app').objectStore('app').get('data');
          q.onsuccess = () => { db.close(); resolve(q.result ? JSON.stringify(q.result) : null); };
          q.onerror = () => { db.close(); resolve(null); };
        } catch (e) { db.close(); resolve(null); }
      };
    }, () => resolve(null));
  })
""")

private fun idbPut(key: String, value: JsAny): Promise<JsAny?> = js("""
  new Promise((resolve, reject) => {
    const r = indexedDB.open('TaktApp', 1);
    r.onupgradeneeded = () => r.result.createObjectStore('kv');
    r.onerror = () => reject(r.error);
    r.onsuccess = () => {
      const db = r.result;
      const tx = db.transaction('kv', 'readwrite');
      tx.objectStore('kv').put(value, key);
      tx.oncomplete = () => { db.close(); resolve(null); };
      tx.onabort = tx.onerror = () => { db.close(); reject(tx.error); };
    };
  })
""")

private fun idbGetBytes(key: String): Promise<Int8Array?> = js("""
  new Promise((resolve, reject) => {
    const r = indexedDB.open('TaktApp', 1);
    r.onupgradeneeded = () => r.result.createObjectStore('kv');
    r.onerror = () => reject(r.error);
    r.onsuccess = () => {
      const db = r.result;
      const q = db.transaction('kv').objectStore('kv').get(key);
      q.onsuccess = () => { db.close(); resolve(q.result == null ? null : new Int8Array(q.result)); };
      q.onerror = () => { db.close(); reject(q.error); };
    };
  })
""")

private fun idbDelete(key: String): Promise<JsAny?> = js("""
  new Promise((resolve, reject) => {
    const r = indexedDB.open('TaktApp', 1);
    r.onupgradeneeded = () => r.result.createObjectStore('kv');
    r.onerror = () => reject(r.error);
    r.onsuccess = () => {
      const db = r.result;
      const tx = db.transaction('kv', 'readwrite');
      tx.objectStore('kv').delete(key);
      tx.oncomplete = () => { db.close(); resolve(null); };
      tx.onabort = tx.onerror = () => { db.close(); reject(tx.error); };
    };
  })
""")

private fun idbKeys(): Promise<JsString> = js("""
  new Promise((resolve, reject) => {
    const r = indexedDB.open('TaktApp', 1);
    r.onupgradeneeded = () => r.result.createObjectStore('kv');
    r.onerror = () => reject(r.error);
    r.onsuccess = () => {
      const db = r.result;
      const q = db.transaction('kv').objectStore('kv').getAllKeys();
      q.onsuccess = () => { db.close(); resolve(q.result.map(String).join('\n')); };
      q.onerror = () => { db.close(); reject(q.error); };
    };
  })
""")

private fun bufferOf(a: Int8Array): JsAny = js("a.buffer")

internal fun ByteArray.toInt8Array(): Int8Array {
    val out = Int8Array(size)
    for (i in indices) out[i] = this[i]
    return out
}

internal fun Int8Array.toByteArray(): ByteArray = ByteArray(length) { this[it] }

private class IdbDocumentStore : DocumentStore {
    override suspend fun read(): String? =
        idbGetText("calendar").await<JsString?>()?.toString() ?: legacyPrototypeJson().await<JsString?>()?.toString()

    override suspend fun write(text: String) {
        idbPut("calendar", text.toJsString()).await<JsAny?>()
    }
}

private class IdbBlobStore : BlobStore {
    override suspend fun put(id: String, bytes: ByteArray) {
        idbPut("blob:$id", bufferOf(bytes.toInt8Array())).await<JsAny?>()
    }

    override suspend fun get(id: String): ByteArray? = idbGetBytes("blob:$id").await<Int8Array?>()?.toByteArray()
    override suspend fun delete(id: String) {
        idbDelete("blob:$id").await<JsAny?>()
    }

    override suspend fun ids(): Set<String> =
        idbKeys().await<JsString>().toString().split('\n').filter { it.startsWith("blob:") }.map { it.removePrefix("blob:") }.toSet()
}
