package io.github.parthkinkar.openink.sync

import android.accounts.Account
import android.content.Context
import android.content.Intent
import com.google.android.gms.auth.GoogleAuthUtil
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.AuthorizationResult
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Task
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.net.HttpURLConnection
import java.net.URL
import java.net.URLEncoder
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Google's in-app sign-in for Drive (Google Identity Services, part of Play Services). We only ask
 * for `drive.file`: Openink can see and change only the files it created itself, nothing else in
 * the user's Drive. Google recognises the app by its package name + signing key (registered in
 * Google Cloud Console), so there's no secret in the app.
 */
object GoogleAuth {

    const val DRIVE_FILE_SCOPE = "https://www.googleapis.com/auth/drive.file"

    private fun request(email: String?): AuthorizationRequest =
        AuthorizationRequest.builder()
            .setRequestedScopes(listOf(Scope(DRIVE_FILE_SCOPE)))
            .apply { if (email != null) setAccount(Account(email, "com.google")) }
            .build()

    /**
     * Starts connecting. If the result [AuthorizationResult.hasResolution], show its pending intent
     * (Google's account picker / permission sheet) and pass the returned intent to [resultFromIntent].
     */
    suspend fun authorize(context: Context, email: String? = null): AuthorizationResult =
        Identity.getAuthorizationClient(context).authorize(request(email)).await()

    fun resultFromIntent(context: Context, data: Intent?): AuthorizationResult =
        Identity.getAuthorizationClient(context).getAuthorizationResultFromIntent(data)

    /** An access token without any UI, or null if the user has to connect again. */
    suspend fun silentToken(context: Context, email: String): String? {
        val result = authorize(context, email)
        return if (result.hasResolution()) null else result.accessToken
    }

    /**
     * Drops [token] from Google Play services' cache. Without this, [authorize] keeps handing out
     * a token that no longer works (e.g. after access was withdrawn) until it expires, even to a
     * freshly reinstalled app.
     */
    suspend fun clearToken(context: Context, token: String) = withContext(Dispatchers.IO) {
        runCatching { GoogleAuthUtil.clearToken(context, token) }
    }

    /** Withdraws Openink's access to the user's Drive (best effort; works offline-tolerant). */
    suspend fun revoke(token: String) = withContext(Dispatchers.IO) {
        runCatching {
            val c = URL("https://oauth2.googleapis.com/revoke").openConnection() as HttpURLConnection
            c.requestMethod = "POST"
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/x-www-form-urlencoded")
            c.outputStream.use { it.write("token=${URLEncoder.encode(token, "UTF-8")}".toByteArray()) }
            c.responseCode
            c.disconnect()
        }
    }
}

/** Waits for a Play Services [Task] without blocking a thread. */
suspend fun <T> Task<T>.await(): T = suspendCancellableCoroutine { cont ->
    addOnSuccessListener { cont.resume(it) }
    addOnFailureListener { cont.resumeWithException(it) }
    addOnCanceledListener { cont.cancel() }
}
