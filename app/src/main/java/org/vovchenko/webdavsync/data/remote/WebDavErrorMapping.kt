package org.vovchenko.webdavsync.data.remote

import at.bitfire.dav4jvm.ktor.exception.HttpException
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException
import javax.net.ssl.SSLHandshakeException
import javax.net.ssl.SSLPeerUnverifiedException

/** Maps low-level transport exceptions to [WebDavException] (plan Phase 2 "Error mapping"). */
internal fun Throwable.toWebDavException(): WebDavException = when (this) {
    is WebDavException -> this
    is SSLHandshakeException, is SSLPeerUnverifiedException -> WebDavException.CertificateUntrusted(this)
    is SSLException -> WebDavException.CertificateUntrusted(this)
    is SocketTimeoutException -> WebDavException.Timeout(this)
    is UnknownHostException, is ConnectException -> WebDavException.NetworkError(this)
    // dav4jvm's HTTP errors are not IOExceptions. Without this branch a DELETE of a file that is
    // already gone (404) or a rejected sign-in (401) surfaced as Unknown.
    is HttpException -> statusCode?.let { code -> toServerOrAuthError(code, this) } ?: WebDavException.Unknown(this)
    // Its message may name a status code ("206 …"); it is a protocol problem, not that status.
    is UnusableRangeResponse -> WebDavException.Unknown(this)
    is IOException -> httpCodeFromMessage(message)?.let { code -> toServerOrAuthError(code, this) }
        ?: WebDavException.NetworkError(this)
    else -> WebDavException.Unknown(this)
}

private fun toServerOrAuthError(code: Int, cause: Throwable): WebDavException = when (code) {
    401, 403 -> WebDavException.AuthenticationFailed(cause)
    404 -> WebDavException.NotFound(cause.message?.take(200) ?: "")
    else -> WebDavException.ServerError(code, cause)
}

internal suspend fun <T> runCatchingWebDav(block: suspend () -> T): Result<T> = withContext(Dispatchers.IO) {
    try {
        Result.success(block())
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        Result.failure(e.toWebDavException())
    }
}
