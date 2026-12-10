package com.omnichat.shared.util

expect fun currentTimeMillis(): Long

expect fun randomUuid(): String

interface Cancellable {
    fun cancel()
}
