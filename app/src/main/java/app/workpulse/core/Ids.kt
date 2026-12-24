package app.workpulse.core

import java.util.UUID

object Ids {
    /** Name-based UUID: the same inputs always give the same id, which makes uploads idempotent. */
    fun stable(vararg parts: String): String =
        UUID.nameUUIDFromBytes(parts.joinToString("|").toByteArray(Charsets.UTF_8)).toString()

    fun random(): String = UUID.randomUUID().toString()
}
