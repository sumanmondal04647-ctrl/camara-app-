package com.example.camera

import android.graphics.Bitmap
import com.example.domain.model.CubeLut3D
import java.io.BufferedReader
import java.io.InputStream
import java.io.InputStreamReader
import java.nio.ByteBuffer
import kotlin.math.floor

sealed class LutParseResult {
    data class Success(val lut: CubeLut3D) : LutParseResult()
    data class Error(val message: String) : LutParseResult()
}

object LutParser {

    fun parseCubeStream(inputStream: InputStream, fallbackTitle: String = "Custom LUT"): LutParseResult {
        return try {
            val reader = BufferedReader(InputStreamReader(inputStream))
            var title = fallbackTitle
            var size3d = -1
            var domainMin = floatArrayOf(0f, 0f, 0f)
            var domainMax = floatArrayOf(1f, 1f, 1f)
            val values = ArrayList<Float>(17 * 17 * 17 * 3)

            reader.useLines { lines ->
                for (rawLine in lines) {
                    val line = rawLine.trim()
                    if (line.isEmpty() || line.startsWith("#")) continue

                    when {
                        line.startsWith("TITLE", ignoreCase = true) -> {
                            title = line.substringAfter("TITLE", "").trim().trim('"')
                                .ifEmpty { fallbackTitle }
                        }
                        line.startsWith("LUT_1D_SIZE", ignoreCase = true) -> {
                            return LutParseResult.Error("1D .cube LUTs are not supported; please import a 3D .cube LUT.")
                        }
                        line.startsWith("LUT_3D_SIZE", ignoreCase = true) -> {
                            val parsed = line.split(Regex("\\s+")).getOrNull(1)?.toIntOrNull()
                            if (parsed == null || parsed < 2 || parsed > 65) {
                                return LutParseResult.Error("Invalid LUT_3D_SIZE (supported range: 2..65).")
                            }
                            size3d = parsed
                        }
                        line.startsWith("DOMAIN_MIN", ignoreCase = true) -> {
                            val parts = line.split(Regex("\\s+"))
                            if (parts.size >= 4) {
                                domainMin = floatArrayOf(
                                    parts[1].toFloatOrNull() ?: 0f,
                                    parts[2].toFloatOrNull() ?: 0f,
                                    parts[3].toFloatOrNull() ?: 0f
                                )
                            }
                        }
                        line.startsWith("DOMAIN_MAX", ignoreCase = true) -> {
                            val parts = line.split(Regex("\\s+"))
                            if (parts.size >= 4) {
                                domainMax = floatArrayOf(
                                    parts[1].toFloatOrNull() ?: 1f,
                                    parts[2].toFloatOrNull() ?: 1f,
                                    parts[3].toFloatOrNull() ?: 1f
                                )
                            }
                        }
                        else -> {
                            val parts = line.split(Regex("\\s+"))
                            if (parts.size >= 3) {
                                val r = parts[0].toFloatOrNull()
                                val g = parts[1].toFloatOrNull()
                                val b = parts[2].toFloatOrNull()
                                if (r != null && g != null && b != null) {
                                    values.add(r.coerceIn(0f, 1f))
                                    values.add(g.coerceIn(0f, 1f))
                                    values.add(b.coerceIn(0f, 1f))
                                }
                            }
                        }
                    }
                }
            }

            if (size3d <= 0) {
                return LutParseResult.Error("Missing LUT_3D_SIZE header in .cube file.")
            }
            val expectedTriplets = size3d * size3d * size3d
            if (values.size != expectedTriplets * 3) {
                return LutParseResult.Error(
                    "Invalid .cube data count: expected $expectedTriplets RGB entries for ${size3d}x${size3d}x${size3d}, found ${values.size / 3}."
                )
            }
            LutParseResult.Success(
                CubeLut3D(
                    title = title,
                    size = size3d,
                    domainMin = domainMin,
                    domainMax = domainMax,
                    data = values.toFloatArray()
                )
            )
        } catch (e: Exception) {
            LutParseResult.Error("Failed to read .cube LUT: ${e.message ?: "Unknown error"}")
        }
    }

    /**
     * Trilinear interpolation for CPU photo pipeline.
     */
    fun applyTrilinear(lut: CubeLut3D, rIn: Float, gIn: Float, bIn: Float, intensity: Float): FloatArray {
        val n = lut.size
        val maxIdx = (n - 1).toFloat()
        val rn = ((rIn - lut.domainMin[0]) / (lut.domainMax[0] - lut.domainMin[0]).coerceAtLeast(1e-4f)).coerceIn(0f, 1f) * maxIdx
        val gn = ((gIn - lut.domainMin[1]) / (lut.domainMax[1] - lut.domainMin[1]).coerceAtLeast(1e-4f)).coerceIn(0f, 1f) * maxIdx
        val bn = ((bIn - lut.domainMin[2]) / (lut.domainMax[2] - lut.domainMin[2]).coerceAtLeast(1e-4f)).coerceIn(0f, 1f) * maxIdx

        val r0 = floor(rn).toInt().coerceIn(0, n - 1)
        val g0 = floor(gn).toInt().coerceIn(0, n - 1)
        val b0 = floor(bn).toInt().coerceIn(0, n - 1)
        val r1 = (r0 + 1).coerceAtMost(n - 1)
        val g1 = (g0 + 1).coerceAtMost(n - 1)
        val b1 = (b0 + 1).coerceAtMost(n - 1)

        val fr = rn - r0
        val fg = gn - g0
        val fb = bn - b0

        val data = lut.data
        fun sample(ri: Int, gi: Int, bi: Int, c: Int): Float {
            return data[(bi * n * n + gi * n + ri) * 3 + c]
        }

        val out = FloatArray(3)
        for (c in 0..2) {
            val c000 = sample(r0, g0, b0, c)
            val c100 = sample(r1, g0, b0, c)
            val c010 = sample(r0, g1, b0, c)
            val c110 = sample(r1, g1, b0, c)
            val c001 = sample(r0, g0, b1, c)
            val c101 = sample(r1, g0, b1, c)
            val c011 = sample(r0, g1, b1, c)
            val c111 = sample(r1, g1, b1, c)

            val c00 = c000 + (c100 - c000) * fr
            val c10 = c010 + (c110 - c010) * fr
            val c01 = c001 + (c101 - c001) * fr
            val c11 = c011 + (c111 - c011) * fr

            val c0 = c00 + (c10 - c00) * fg
            val c1 = c01 + (c11 - c01) * fg
            val lutVal = c0 + (c1 - c0) * fb
            val orig = when (c) { 0 -> rIn; 1 -> gIn; else -> bIn }
            out[c] = (orig + (lutVal - orig) * intensity).coerceIn(0f, 1f)
        }
        return out
    }

    /**
     * Packs a 3D LUT (size N) into a 2D tiled RGBA ByteBuffer of width = N*N, height = N
     * for universal OpenGL ES 2.0 compatibility across all Android GPUs.
     */
    fun packTo2DTiledRgba(lut: CubeLut3D): ByteBuffer {
        val n = lut.size
        val width = n * n
        val height = n
        val buffer = ByteBuffer.allocateDirect(width * height * 4)
        for (g in 0 until n) {
            for (b in 0 until n) {
                for (r in 0 until n) {
                    val base = (b * n * n + g * n + r) * 3
                    buffer.put((lut.data[base] * 255f + 0.5f).toInt().coerceIn(0, 255).toByte())
                    buffer.put((lut.data[base + 1] * 255f + 0.5f).toInt().coerceIn(0, 255).toByte())
                    buffer.put((lut.data[base + 2] * 255f + 0.5f).toInt().coerceIn(0, 255).toByte())
                    buffer.put(255.toByte())
                }
            }
        }
        buffer.flip()
        return buffer
    }

    /**
     * Serializes parsed LUT back to a compact .cube file for local persistence.
     */
    fun serializeCube(lut: CubeLut3D): String {
        val sb = StringBuilder()
        sb.append("TITLE \"").append(lut.title.replace("\"", "")).append("\"\n")
        sb.append("LUT_3D_SIZE ").append(lut.size).append("\n")
        var i = 0
        while (i < lut.data.size) {
            sb.append(String.format(java.util.Locale.US, "%.6f %.6f %.6f\n", lut.data[i], lut.data[i + 1], lut.data[i + 2]))
            i += 3
        }
        return sb.toString()
    }
}
