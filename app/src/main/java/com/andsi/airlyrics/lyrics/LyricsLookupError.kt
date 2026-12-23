package com.andsi.airlyrics.lyrics

class LyricsLookupException(
    val providerId: String,
    val providerName: String,
    val errorType: LyricsLookupErrorType,
    val detailMessage: String,
    cause: Throwable? = null,
) : Exception(detailMessage, cause)

internal fun Throwable.isLyricsNetworkFailure(): Boolean = when (this) {
    is LyricsLookupException -> errorType == LyricsLookupErrorType.NetworkError
    is java.net.SocketException, is java.net.SocketTimeoutException, is java.net.UnknownHostException -> true
    else -> false
}

enum class LyricsLookupErrorType {
    NotFound,
    NeedCredential,
    RateLimited,
    RestrictedLyrics,
    HttpError,
    NetworkError,
    ParseError,
    NativeError,
    Unknown;

    companion object {
        fun fromNativeName(name: String?): LyricsLookupErrorType {
            return when (name.orEmpty()) {
                "NotFound" -> NotFound
                "NeedCredential" -> NeedCredential
                "RateLimited" -> RateLimited
                "RestrictedLyrics" -> RestrictedLyrics
                "HttpError" -> HttpError
                "NetworkError" -> NetworkError
                "ParseError" -> ParseError
                "NativeError" -> NativeError
                "SerializeError" -> NativeError
                else -> Unknown
            }
        }
    }
}
