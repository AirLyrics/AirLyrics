package com.andsi.airlyrics.apple

import android.content.Context

object AppleMusicAccount {
    private val sessionLock = Any()
    private var generation = 0L

    suspend fun completeLogin(context: Context, mediaUserToken: String): Result<AppleMusicSession> {
        val token = mediaUserToken.trim()
        if (token.isEmpty()) return Result.failure(IllegalArgumentException("Token is empty"))
        val myGeneration = synchronized(sessionLock) { ++generation }
        val developerToken = AppleMusicWebClient.developerToken(context).getOrElse { return Result.failure(it) }
        val storefront = AppleMusicWebClient.resolveStorefront(token, developerToken)
            .getOrElse { return Result.failure(it) }
        val session = AppleMusicSession(token, storefront, System.currentTimeMillis())
        return saveIfCurrent(context, session, myGeneration, "Login superseded")
    }

    suspend fun refresh(context: Context): Result<AppleMusicSession> {
        val (existing, myGeneration) = synchronized(sessionLock) {
            val session = AppleMusicSessionStore.load(context)
                ?: return Result.failure(IllegalStateException("Not signed in"))
            session to ++generation
        }
        val developerToken = AppleMusicWebClient.developerToken(context).getOrElse { return Result.failure(it) }
        val storefront = AppleMusicWebClient.resolveStorefront(existing.mediaUserToken, developerToken)
            .getOrElse { return Result.failure(it) }
        return saveIfCurrent(context, existing.copy(storefront = storefront), myGeneration, "Refresh superseded")
    }

    fun logout(context: Context) {
        synchronized(sessionLock) {
            generation++
            AppleMusicSessionStore.clear(context)
        }
    }

    private fun saveIfCurrent(
        context: Context,
        session: AppleMusicSession,
        expectedGeneration: Long,
        supersededMessage: String,
    ): Result<AppleMusicSession> = synchronized(sessionLock) {
        // Logout must also exclude writes from requests that finished just before the generation check.
        if (generation != expectedGeneration) {
            return@synchronized Result.failure(IllegalStateException(supersededMessage))
        }
        runCatching {
            AppleMusicSessionStore.save(context, session)
            session
        }
    }
}
