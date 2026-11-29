package dev.nativeclients.harbor.market

import java.io.IOException

internal data class SubscriptionChange(val added: Set<String>, val removed: Set<String>)

/** One instance per physical socket. Each subscribe request produces one ordered snapshot. */
internal class TopicSequences {
    private var desired = emptySet<String>()
    private val outstanding = mutableMapOf<String, Int>()
    private val last = mutableMapOf<String, Long>()

    val hasPending: Boolean get() = desired.any { it !in last }

    fun replace(next: Set<String>): SubscriptionChange {
        val change = SubscriptionChange(next - desired, desired - next)
        desired = next
        change.removed.forEach(last::remove)
        change.added.forEach { topic -> outstanding[topic] = (outstanding[topic] ?: 0) + 1 }
        return change
    }

    fun accept(topic: String, snapshot: Boolean, sequence: Long): Boolean {
        if (snapshot) {
            val remaining = outstanding[topic] ?: return false
            if (remaining > 1) {
                outstanding[topic] = remaining - 1
                return false
            }
            outstanding.remove(topic)
            if (topic !in desired) return false
        } else {
            val previous = last[topic] ?: return false
            if (sequence <= previous) return false
            if (sequence != previous + 1) throw IOException("Sequence gap for $topic")
        }
        last[topic] = sequence
        return true
    }
}
