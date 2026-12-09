package net.papierkorb2292.command_crafter.editor.processing.string_range_tree

import com.mojang.datafixers.util.Pair
import com.mojang.serialization.DataResult
import com.mojang.serialization.Dynamic
import com.mojang.serialization.DynamicOps
import com.mojang.serialization.MapLike
import net.papierkorb2292.command_crafter.Util
import java.util.*
import java.util.function.BiConsumer
import java.util.function.Consumer
import java.util.stream.Stream

class AccessedKeysWatcherDynamicOps<T : Any>(override val delegate: DynamicOps<T>): DelegatingDynamicOps<T> {
    // accessedKeyNodes uses an identity hash set, accessedKey uses a faster list
    val accessedKeyNodes = IdentityHashMap<T, MutableSet<T>>()
    val accessedKeys = IdentityHashMap<T, MutableList<T>>()
    val keyToMap = IdentityHashMap<T, T>()

    private fun addAccessedKey(map: T, key: T) {
        accessedKeys.getOrPut(map) { ArrayList() } += key
        accessedKeyNodes.getOrPut(map) { Collections.newSetFromMap(IdentityHashMap()) } += key
        keyToMap[key] = map
    }

    private fun addAccessedKey(map: T, key: String) {
        accessedKeys.getOrPut(map) { ArrayList() } += delegate.createString(key)
        // No need to add it to the other maps, since this instance isn't used anywhere else
    }

    override fun getMapValues(input: T): DataResult<Stream<Pair<T, T>>> =
        delegate.getMapValues(input).map { entryStream ->
            entryStream.map {
                addAccessedKey(input, it.first)
                it
            }
        }
    override fun getMapEntries(input: T): DataResult<Consumer<BiConsumer<T, T>>> =
        delegate.getMapEntries(input).map { entryConsumer ->
            Consumer { biConsumer ->
                entryConsumer.accept { key, value : T? ->
                    addAccessedKey(input, key)
                    biConsumer.accept(key, Util.nullIsFine<T>(value)) // Minecraft doesn't properly null mark this...
                }
            }
        }
    override fun getMap(input: T): DataResult<MapLike<T>> =
        delegate.getMap(input).map { delegateMap ->
            object : MapLike<T> {
                override fun get(key: T): T? {
                    addAccessedKey(input, key)
                    return delegateMap.get(key)
                }
                override fun get(key: String): T? {
                    addAccessedKey(input, key)
                    return delegateMap.get(key)
                }

                override fun entries(): Stream<Pair<T, T>> {
                    return delegateMap.entries().map {
                        addAccessedKey(input, it.first)
                        it
                    }
                }

                override fun toString(): String {
                    return delegateMap.toString()
                }
            }
        }
    override fun get(input: T, key: String): DataResult<T> {
        addAccessedKey(input, delegate.createString(key))
        return delegate.get(input, key)
    }
    override fun getGeneric(input: T, key: T): DataResult<T> {
        addAccessedKey(input, key)
        return delegate.getGeneric(input, key)
    }

    fun getParentLinks(ops: DynamicOps<T>) = object : ParentLinks {
        override fun getParent(node: Any): Dynamic<*>? {
            val map = keyToMap[node as Any?]
            return if(map != null) Dynamic(ops, map) else null
        }
    }
}