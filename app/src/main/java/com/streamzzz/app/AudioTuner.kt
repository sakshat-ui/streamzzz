package com.streamzzz.app

import java.lang.reflect.Method
import java.util.IdentityHashMap

// Changes mic and game volume. Uses our own audio engine when it is running.
// If not, it tries the library's own volume functions by name.
class AudioTuner(private val sourceProvider: () -> Any?) {

    private val micNames = listOf("setMicrophoneVolume", "setMicVolume", "setMicrophoneGain")
    private val gameNames = listOf(
        "setInternalVolume", "setGameVolume", "setInternalAudioVolume", "setInternalGain"
    )

    fun setMicVolume(v: Float): Boolean {
        VoiceState.micGain = v
        if (VoiceState.hookActive) return true
        val root = sourceProvider() ?: return false
        if (invoke(root, micNames, v)) return true
        if (root.javaClass.simpleName == "MicrophoneSource") {
            return invoke(root, listOf("setVolume"), v)
        }
        return false
    }

    fun setGameVolume(v: Float): Boolean {
        VoiceState.gameGain = v
        if (VoiceState.hookActive) return true
        val root = sourceProvider() ?: return false
        if (invoke(root, gameNames, v)) return true
        if (root.javaClass.simpleName == "InternalAudioSource") {
            return invoke(root, listOf("setVolume"), v)
        }
        return false
    }

    // Short text about what the audio source offers. Shown if volume control fails.
    fun describe(): String {
        val root = sourceProvider() ?: return "No audio source."
        val sb = StringBuilder(root.javaClass.simpleName)
        for (t in targets(root)) {
            val names = methodsOf(t.javaClass)
                .map { it.name }
                .filter { n -> n.contains("olume", true) || n.contains("mute", true) }
                .distinct()
            sb.append("\n").append(t.javaClass.simpleName).append(": ")
                .append(if (names.isEmpty()) "-" else names.joinToString(", "))
        }
        return sb.toString()
    }

    private fun invoke(root: Any, names: List<String>, v: Float): Boolean {
        for (target in targets(root)) {
            for (m in methodsOf(target.javaClass)) {
                if (m.name !in names || m.parameterTypes.size != 1) continue
                val arg: Any = when (m.parameterTypes[0]) {
                    java.lang.Float.TYPE, java.lang.Float::class.java -> v
                    java.lang.Double.TYPE, java.lang.Double::class.java -> v.toDouble()
                    else -> continue
                }
                try {
                    m.isAccessible = true
                    m.invoke(target, arg)
                    return true
                } catch (ignored: Exception) {
                }
            }
        }
        return false
    }

    private fun methodsOf(c: Class<*>): List<Method> {
        val out = ArrayList<Method>()
        var k: Class<*>? = c
        while (k != null && k != Any::class.java) {
            try {
                out.addAll(k.declaredMethods)
            } catch (ignored: Throwable) {
            }
            k = k.superclass
        }
        return out
    }

    // The source itself plus the helper objects stored inside it (two levels deep).
    private fun targets(root: Any): List<Any> {
        val out = ArrayList<Any>()
        out.add(root)
        val seen = IdentityHashMap<Any, Boolean>()
        seen[root] = true

        fun walk(o: Any, depth: Int) {
            if (depth > 2) return
            var k: Class<*>? = o.javaClass
            while (k != null && k != Any::class.java) {
                val fields = try {
                    k.declaredFields
                } catch (ignored: Throwable) {
                    emptyArray()
                }
                for (f in fields) {
                    if (f.type.isPrimitive || java.lang.reflect.Modifier.isStatic(f.modifiers)) continue
                    try {
                        f.isAccessible = true
                        val v = f.get(o) ?: continue
                        val n = v.javaClass.name
                        if (n.startsWith("java.") || n.startsWith("kotlin.") || n.startsWith("android.")) continue
                        if (seen.put(v, true) == null) {
                            out.add(v)
                            walk(v, depth + 1)
                        }
                    } catch (ignored: Exception) {
                    }
                }
                k = k.superclass
            }
        }

        walk(root, 1)
        return out
    }
}
