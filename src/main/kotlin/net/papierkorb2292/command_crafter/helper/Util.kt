package net.papierkorb2292.command_crafter.helper

import com.google.gson.reflect.TypeToken
import com.mojang.datafixers.util.Pair
import com.mojang.serialization.Codec
import com.mojang.serialization.DataResult
import com.mojang.serialization.DynamicOps
import net.minecraft.commands.CommandSourceStack
import net.minecraft.core.RegistryAccess
import net.minecraft.server.MinecraftServer
import net.papierkorb2292.command_crafter.editor.processing.codecmod.ExtraDecoderBehavior
import net.papierkorb2292.command_crafter.mixin.editor.debugger.CommandSourceStackAccessor
import java.lang.reflect.Type
import java.util.*
import java.util.concurrent.Semaphore

inline fun IntList.binarySearch(fromIndex: Int = 0, toIndex: Int = size, comparison: (index: Int) -> Int): Int {
    return (fromIndex until toIndex).binarySearch(comparison)
}

fun IntList.binarySearch(value: Int, fromIndex: Int = 0, toIndex: Int = size): Int {
    return binarySearch(fromIndex, toIndex) { this[it].compareTo(value) }
}

inline fun IntRange.binarySearch(comparison: (Int) -> Int): Int {
    var low = this.start
    var high = this.endInclusive

    while (low <= high) {
        val mid = (low + high).ushr(1)
        val cmp = comparison(mid)

        when {
            cmp < 0 -> low = mid + 1
            cmp > 0 -> high = mid - 1
            else -> return mid
        }
    }

    return low.inv()
}

fun roundUpBinarySearch(index: Int): Int {
    // Turn negative values into -(index + 1) or index.inv()
    return index xor (index shr 31)
}

fun roundDownBinarySearch(index: Int): Int {
    val neg = (index shr 31)
    return (index xor neg) + neg
}

inline fun <reified T> arrayOfNotNull(vararg elements: T?): Array<T> {
    var index = 0
    return Array(elements.count { it != null }) {
        while (elements[index] == null) index++
        elements[index++]!!
    }
}

inline fun <T> Semaphore.withAcquired(block: () -> T): T {
    acquire()
    try {
        return block()
    } finally {
        release()
    }
}

fun <T> ScopedValue<T>.getOrNull(): T? =
    if(isBound) get() else null

fun <T> ThreadLocal<T>.getOrNull(): T? =
    get().also { if(it == null) remove() }

inline fun <TValue, TResult> ThreadLocal<TValue>.runWithValueSwap(value: TValue?, block: () -> TResult): TResult {
    val previousValue = get()
    if(value != null) set(value) else remove()
    try {
        return block()
    } finally {
        if(previousValue == null) remove() else set(previousValue)
    }
}

fun ScopedValue<Boolean>.getOrFalse(): Boolean =
    // get() could still return null in some cases, like after PackratParserAdditionalArgs.temporarilyClearArgs()
    if(isBound) (get() ?: false) else false

fun <R> (() -> R).memoize(): () -> R = lazy(this)::value

fun <P, R> ((P) -> R).memoizeLast() = object : (P) -> R {
    private var initialized = false
    private var lastParam: P? = null
    private var lastResult: R? = null

    override fun invoke(p: P): R {
        if (p != lastParam || !initialized) {
            // Call delegate function first, in case it throws an exception
            lastResult = this@memoizeLast(p)
            lastParam = p
            initialized = true
        }
        @Suppress("UNCHECKED_CAST")
        return lastResult as R
    }

    override fun toString() = "MemoizeLastFun(delegate=${this@memoizeLast}, initialized=$initialized, lastParam=$lastParam, lastResult=$lastResult)"
}

fun <P1, P2, R> ((P1, P2) -> R).memoizeLast() = object : (P1, P2) -> R {
    private var initialized = false
    private var lastParam1: P1? = null
    private var lastParam2: P2? = null
    private var lastResult: R? = null

    override fun invoke(p1: P1, p2: P2): R {
        if (p1 != lastParam1 || p2 != lastParam2 || !initialized) {
            // Call delegate function first, in case it throws an exception
            lastResult = this@memoizeLast(p1, p2)
            lastParam1 = p1
            lastParam2 = p2
            initialized = true
        }
        @Suppress("UNCHECKED_CAST")
        return lastResult as R
    }
}

inline fun <reified T> getType(): Type = object : TypeToken<T>() {}.type

fun <T> Collection<T>?.concatNullable(other: Collection<T>?): Collection<T>? = when {
    this == null -> other
    other == null -> this
    else -> this + other
}
fun <T> MutableCollection<T>?.appendNullable(other: MutableCollection<T>?): MutableCollection<T>? = when {
    this == null -> other?.toMutableList()
    other == null -> this
    else -> this.toMutableList().apply { addAll(other) }
}

fun String.ensurePrefixed(prefix: String) = if(this.startsWith(prefix)) this else prefix + this
fun String.ensurePrefixed(prefix: Char) = if(this.startsWith(prefix)) this else prefix + this

fun <A : Any> Codec<A>.orEmpty(defaultValue: A): Codec<A> = object : Codec<A> {
    override fun <T : Any> encode(input: A, ops: DynamicOps<T>, prefix: T): DataResult<T> {
        return if(input == defaultValue) DataResult.success(prefix) else this@orEmpty.encode(input, ops, prefix)
    }

    override fun <T : Any> decode(ops: DynamicOps<T>, input: T): DataResult<Pair<A, T>> {
        if(input == ops.empty()) {
            // Add suggestions from other codec
            val branchBehavior = ExtraDecoderBehavior.getCurrentBehavior(ops)?.branchBehavior
            if(branchBehavior != null && !branchBehavior.isShortCircuit())
                this@orEmpty.decode(ops, input)

            return DataResult.success(Pair.of(defaultValue, ops.emptyList()))
        }
        return this@orEmpty.decode(ops, input)
    }
}

fun <T: Any> Optional<Optional<T>>.flatten(): Optional<T> =
    if(isEmpty) Optional.empty() else get()
fun <TParent: Any, TChild : TParent> Optional<TChild>.cast(): Optional<TParent> =
    Optional.ofNullable(orElse(null))

// Can be cast to this type, because that is the value assigned in the ReloadableServerResources constructor
val MinecraftServer.lootRegistries: RegistryAccess
    get() = reloadableRegistries().lookup() as RegistryAccess

fun CommandSourceStack.configureOutput(silent: Boolean) = CommandSourceStackAccessor.callInit(
    (this as CommandSourceStackAccessor).source,
    position,
    rotation,
    level,
    permissions(),
    (this as CommandSourceStackAccessor).namesProvider,
    server,
    entity,
    silent,
    callback(),
    anchor,
    signingContext,
    chatMessageChainer
)