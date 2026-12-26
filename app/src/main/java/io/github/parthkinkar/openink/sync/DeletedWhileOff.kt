package io.github.parthkinkar.openink.sync

import org.json.JSONArray
import org.json.JSONObject
import java.security.MessageDigest
import java.util.UUID

/**
 * What was deleted here and Drive doesn't know about yet, kept while sync is off (saved as
 * `files/sync_deletes.json`; [SyncState] itself goes away on Disconnect). Connecting the same
 * account again sends these deletes on, instead of downloading the deleted things anew. Only ids, and
 * a salted fingerprint to recognise the account: Disconnect forgets the address itself.
 */
data class DeletedWhileOff(
    val salt: String,
    val accountPrint: String,
    val notebooks: Set<String> = emptySet(),
    /** Folders and tags. */
    val items: Set<String> = emptySet(),
) {
    fun toJson(): JSONObject = JSONObject()
        .put("salt", salt)
        .put("accountPrint", accountPrint)
        .put("notebooks", JSONArray(notebooks.sorted()))
        .put("items", JSONArray(items.sorted()))

    /** Hands the deletes to a new connection; what is in the library (again) is not deleted. */
    fun addTo(st: SyncState, liveNotebooks: Set<String>, liveItems: Set<String>) {
        if (fingerprint(st.account, salt) != accountPrint) return
        st.pendingDeletes += notebooks - liveNotebooks
        val gone = items - liveItems
        st.deletedItems += gone
        st.tombstones += gone
    }

    companion object {
        /** What [st] still had to tell Drive when it was disconnected. */
        fun from(st: SyncState, liveNotebooks: Set<String>, liveItems: Set<String>, salt: String = UUID.randomUUID().toString()) = DeletedWhileOff(
            salt = salt,
            accountPrint = fingerprint(st.account, salt),
            notebooks = (st.pendingDeletes + st.notebooks.keys) - liveNotebooks,
            items = (st.deletedItems + st.syncedItems.orEmpty()) - liveItems,
        )

        fun parse(o: JSONObject) = DeletedWhileOff(o.getString("salt"), o.getString("accountPrint"), o.strings("notebooks"), o.strings("items"))

        private fun fingerprint(account: String, salt: String): String =
            MessageDigest.getInstance("SHA-256").digest("$salt:$account".toByteArray()).joinToString("") { "%02x".format(it) }

        private fun JSONObject.strings(key: String): Set<String> =
            optJSONArray(key)?.let { a -> (0 until a.length()).map { a.getString(it) }.toSet() }.orEmpty()
    }
}
