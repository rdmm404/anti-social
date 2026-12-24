package org.voltr.antisocial.playback

import com.eclipsesource.v8.V8
import com.eclipsesource.v8.V8Value
import org.voltr.antisocial.youtube.JsRuntime
import org.voltr.antisocial.youtube.JsRuntimeFactory

/**
 * The JavaScript engine for the stream-address solver: V8 through j2v8, as SmartTube does. The
 * engine belongs to the thread that made it; the solver does all its work on one thread.
 */
class V8JsRuntime private constructor(private val v8: V8) : JsRuntime {
    override fun execute(script: String): String? = v8.executeStringScript(script)

    override fun setGlobal(name: String, value: String) {
        v8.add(name, value)
    }

    override fun takeGlobal(name: String): String? = try {
        if (v8.getType(name) == V8Value.STRING) v8.getString(name) else null
    } finally {
        v8.addUndefined(name)
    }

    override fun clearGlobal(name: String) {
        v8.addUndefined(name)
    }

    override fun close() {
        v8.release(false)
    }

    companion object {
        val factory = JsRuntimeFactory { V8JsRuntime(V8.createV8Runtime()) }
    }
}
