// Small stand-ins for what KurobaEx's parser used from Android and core-common (GPLv3).
package com.github.k1rakishou.common

import java.util.logging.Logger

object Log {
    fun d(tag: String, message: String) = Logger.getLogger(tag).fine(message)
    fun e(tag: String, message: String) = Logger.getLogger(tag).severe(message)
}

fun <T> mutableListWithCap(initialCapacity: Int): MutableList<T> = ArrayList(initialCapacity.coerceAtLeast(16))
fun <T> mutableListWithCap(collection: Collection<*>): MutableList<T> = mutableListWithCap(collection.size)
fun <K, V> mutableMapWithCap(initialCapacity: Int): MutableMap<K, V> = HashMap(initialCapacity.coerceAtLeast(16))
fun <K, V> mutableMapWithCap(collection: Collection<*>): MutableMap<K, V> = mutableMapWithCap(collection.size)
