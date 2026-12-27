package dev.clintdoes.pocketeditor.engine

import android.content.Context
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.float
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive

class FxDef(val id: String, val name: String, val group: String, val amount: Float, val speed: Float, val size: Float, val soft: Boolean, val source: String)
class TransitionDef(val id: String, val name: String, val group: String, val shader: String, val params: List<Triple<String, String, List<Float>>>, val by: String, val peek: Float)

/** All effects and transitions, read from the app's assets. Plain data: the graphics thread compiles what it needs. */
class Library(ctx: Context) {
    val layerSource = ctx.assets.open("shaders/layer.glsl").bufferedReader().use { it.readText() }
    val fxHead: String
    val fx: List<FxDef>
    val transitions: List<TransitionDef>
    val transitionSource: Map<String, String>

    init {
        val parts = ctx.assets.open("shaders/effects.glsl").bufferedReader().use { it.readText() }.split("\n//@ ")
        fxHead = parts[0] + "\n"
        fx = parts.drop(1).map { p ->
            val head = p.substringBefore('\n').split('|').map { it.trim() }
            val n = head[3].split(' ').map { it.toFloat() }
            FxDef(head[0], head[1], head[2], n[0], n[1], n[2], head.getOrNull(4) == "soft", p.substringAfter('\n'))
        }
        val root = Json.parseToJsonElement(ctx.assets.open("shaders/transitions.json").bufferedReader().use { it.readText() }).jsonObject
        transitionSource = root.getValue("shaders").jsonObject.mapValues { it.value.jsonPrimitive.content }
        transitions = root.getValue("list").jsonArray.map { e ->
            val o = e.jsonObject
            fun s(k: String) = o.getValue(k).jsonPrimitive.content
            TransitionDef(s("id"), s("name"), s("cat"), s("src"), o.getValue("params").jsonObject.map { (k, v) ->
                Triple(k, v.jsonArray[0].jsonPrimitive.content, v.jsonArray[1].jsonArray.map { it.jsonPrimitive.float })
            }, s("by"), o.getValue("peek").jsonPrimitive.float)
        }
    }

    private val fxById = fx.associateBy { it.id }
    private val trById = transitions.associateBy { it.id }
    fun fx(id: String) = fxById[id]
    fun transition(id: String) = trById[id]
}
