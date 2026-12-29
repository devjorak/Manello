package com.manello.core

import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * A 3D hand made by tools/hands/model_hand.py in Blender: a right hand, palm down, in
 * millimetres. x runs to the little finger, y away from the player and z up. The wrist is the origin.
 */
class HandModel private constructor(data: ByteBuffer) {
    val vertexCount: Int
    val indexCount: Int

    /** Joint positions at rest. Bone 0 is the hand, then three for every finger from the thumb on. */
    internal val heads: Array<DoubleArray>
    internal val tails: Array<DoubleArray>

    /** Where the skin of the fingers folds, seen from above: x, y, and the direction of the finger there. */
    val folds: FloatArray by lazy {
        val out = FloatArray(FOLDS.size * 4)
        for ((i, b) in FOLDS.withIndex()) {
            val x = tails[b][0] - heads[b - 1][0]
            val y = tails[b][1] - heads[b - 1][1]
            val long = Math.hypot(x, y)
            out[i * 4] = heads[b][0].toFloat()
            out[i * 4 + 1] = heads[b][1].toFloat()
            out[i * 4 + 2] = (x / long).toFloat()
            out[i * 4 + 3] = (y / long).toFloat()
        }
        out
    }

    /** Per vertex: position (3 floats), normal and colour (4 signed bytes), bones (4 bytes), weights (4 bytes). */
    val vertices: ByteBuffer

    /** Per vertex: how open the spot is, 0 in a deep gap and 255 in the open. */
    val openness: ByteBuffer

    /** Triangles, as unsigned shorts. */
    val indices: ByteBuffer

    init {
        data.order(ByteOrder.LITTLE_ENDIAN)
        require(data.int == 0x31444E48) { "Not a hand model" }
        vertexCount = data.int
        indexCount = data.int
        val bones = data.int
        val h = ArrayList<DoubleArray>()
        val t = ArrayList<DoubleArray>()
        repeat(bones) {
            h += DoubleArray(3) { data.float.toDouble() }
            t += DoubleArray(3) { data.float.toDouble() }
            data.int
        }
        heads = h.toTypedArray()
        tails = t.toTypedArray()
        fun part(size: Int): ByteBuffer {
            val out = ByteBuffer.allocateDirect(size).order(ByteOrder.nativeOrder())
            val from = data.duplicate()
            from.limit(from.position() + size)
            out.put(from)
            out.flip()
            data.position(data.position() + size)
            return out
        }
        vertices = part(vertexCount * STRIDE)
        openness = part((vertexCount + 3) / 4 * 4)
        indices = part(indexCount * 2)
    }

    companion object {
        const val BONES = 16
        const val STRIDE = 24

        /** The bones after the last joint of the thumb and the last two joints of every finger. */
        private val FOLDS = intArrayOf(3, 5, 6, 8, 9, 11, 12, 14, 15)

        private val loaded = java.util.concurrent.ConcurrentHashMap<HandStyle, HandModel>()

        fun of(style: HandStyle): HandModel = loaded.getOrPut(style) {
            val bytes = HandModel::class.java.getResourceAsStream("/${style.file}.bin")!!.use { it.readBytes() }
            HandModel(ByteBuffer.wrap(bytes))
        }

        /** Where the joints are. That is the same for every style. */
        val shared: HandModel get() = of(HandStyle.SLIM)
    }
}
