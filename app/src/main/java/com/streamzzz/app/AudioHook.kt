package com.streamzzz.app

import java.lang.reflect.Field
import java.lang.reflect.InvocationHandler
import java.lang.reflect.InvocationTargetException
import java.lang.reflect.Method
import java.lang.reflect.Modifier
import java.lang.reflect.Proxy
import java.util.IdentityHashMap

// Sits between the library's mic capture and its encoder.
// It changes the mic voice, sets mic and game volume, and mixes in the game sound.
// mode: "mic", "game" or "mix".
class AudioHook(private val mode: String, private val game: GameCapture?) {

    @Volatile var frames = 0L

    private val voice = VoiceEngine(48000)
    private var bufField: Field? = null
    private var offField: Field? = null
    private var sizeField: Field? = null
    private var inspected = false
    private var usable = false

    fun install(root: Any): Boolean {
        if (game != null && !game.start()) return false
        val ok = swap(root, 1, IdentityHashMap())
        if (!ok) game?.stop()
        return ok
    }

    fun release() {
        game?.stop()
    }

    private fun swap(o: Any, depth: Int, seen: IdentityHashMap<Any, Boolean>): Boolean {
        seen[o] = true
        var k: Class<*>? = o.javaClass
        while (k != null && k != Any::class.java) {
            val fields: Array<Field> = try {
                k.declaredFields
            } catch (e: Throwable) {
                emptyArray()
            }
            for (f in fields) {
                if (f.type.isPrimitive || Modifier.isStatic(f.modifiers)) continue
                try {
                    f.isAccessible = true
                    val v = f.get(o) ?: continue
                    if (f.type.isInterface && f.type.name.endsWith("GetMicrophoneData")) {
                        val proxy = Proxy.newProxyInstance(
                            f.type.classLoader, arrayOf(f.type), PcmHandler(v)
                        )
                        f.set(o, proxy)
                        return true
                    }
                    val n = v.javaClass.name
                    if (depth < 3 && !n.startsWith("java.") && !n.startsWith("kotlin.") &&
                        !n.startsWith("android.") && seen[v] == null
                    ) {
                        if (swap(v, depth + 1, seen)) return true
                    }
                } catch (e: Exception) {
                }
            }
            k = k.superclass
        }
        return false
    }

    private inner class PcmHandler(private val target: Any) : InvocationHandler {
        override fun invoke(proxy: Any, method: Method, args: Array<out Any>?): Any? {
            if (method.name == "inputPCMData" && args != null && args.isNotEmpty()) {
                try {
                    process(args[0])
                } catch (e: Throwable) {
                }
            }
            try {
                return if (args == null) method.invoke(target) else method.invoke(target, *args)
            } catch (e: InvocationTargetException) {
                throw e.targetException ?: e
            }
        }
    }

    private fun inspect(frame: Any) {
        inspected = true
        var k: Class<*>? = frame.javaClass
        while (k != null && k != Any::class.java) {
            for (f in k.declaredFields) {
                if (Modifier.isStatic(f.modifiers)) continue
                if (f.type == ByteArray::class.java && bufField == null) {
                    f.isAccessible = true
                    bufField = f
                }
                if (f.type == Int::class.javaPrimitiveType) {
                    if (f.name == "offset" && offField == null) {
                        f.isAccessible = true
                        offField = f
                    }
                    if ((f.name == "size" || f.name == "length") && sizeField == null) {
                        f.isAccessible = true
                        sizeField = f
                    }
                }
            }
            k = k.superclass
        }
        usable = bufField != null
    }

    private fun process(frame: Any) {
        if (!inspected) inspect(frame)
        if (!usable) return
        val buf = bufField?.get(frame) as? ByteArray ?: return
        val off = offField?.getInt(frame) ?: 0
        val size = sizeField?.getInt(frame) ?: (buf.size - off)
        if (size < 2 || off < 0 || off + size > buf.size) return

        val micG = VoiceState.micGain
        val gameG = VoiceState.gameGain
        val gameBytes: ByteArray? = if (mode == "mix") game?.read(size) else null

        var p = off
        val end = off + size - 1
        var q = 0
        var ch = 0
        while (p < end) {
            val raw = ((buf[p].toInt() and 0xFF) or (buf[p + 1].toInt() shl 8)).toShort().toInt()
            val v = raw / 32768f
            var out: Float
            if (mode == "game") {
                out = v * gameG
            } else {
                out = voice.process(v, ch) * micG
                if (gameBytes != null) {
                    val gr = ((gameBytes[q].toInt() and 0xFF) or (gameBytes[q + 1].toInt() shl 8))
                        .toShort().toInt()
                    out += (gr / 32768f) * gameG
                }
            }
            if (out > 1f) out = 1f else if (out < -1f) out = -1f
            val o = (out * 32767f).toInt()
            buf[p] = (o and 0xFF).toByte()
            buf[p + 1] = ((o shr 8) and 0xFF).toByte()
            p += 2
            q += 2
            ch = ch xor 1
        }
        frames++
    }
}
