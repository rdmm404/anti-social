package org.voltr.antisocial.playback

import com.eclipsesource.v8.V8
import com.eclipsesource.v8.V8Value
import org.voltr.antisocial.youtube.JsRuntime
import org.voltr.antisocial.youtube.JsRuntimeFactory

/**
 * The JavaScript engine for the stream-address solver: V8 through j2v8, as SmartTube does. The
 * engine belongs to the thread that made it, so every call takes the lock for its own run
 * (SmartTube's `withLock`), and any thread can use it one at a time.
 */
class V8JsRuntime private constructor(private val v8: V8) : JsRuntime {
    override fun execute(script: String): String? = locked { it.executeStringScript(script) }

    override fun setGlobal(name: String, value: String) {
        locked { it.add(name, value) }
    }

    override fun takeGlobal(name: String): String? = locked {
        try {
            if (it.getType(name) == V8Value.STRING) it.getString(name) else null
        } finally {
            it.addUndefined(name)
        }
    }

    override fun clearGlobal(name: String) {
        locked { it.addUndefined(name) }
    }

    override fun close() {
        locked { it.release(false) }
    }

    private inline fun <T> locked(block: (V8) -> T): T {
        v8.locker.acquire()
        try {
            return block(v8)
        } finally {
            // Released with the engine in close(): its locker is gone then.
            if (!v8.isReleased) v8.locker.release()
        }
    }

    companion object {
        val factory = JsRuntimeFactory {
            val v8 = V8.createV8Runtime()
            // Made on this thread, then freed for the next one that takes the lock.
            v8.locker.release()
            V8JsRuntime(v8)
        }
    }
}
