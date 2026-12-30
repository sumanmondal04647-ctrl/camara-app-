package com.example.camera

import androidx.camera.core.ImageProxy
import java.util.concurrent.locks.ReentrantLock
import kotlin.concurrent.withLock

/**
 * Thread-safe ring buffer holding recent CameraX [ImageProxy] frames for Zero Shutter Lag (ZSL)
 * capture. Evicted and cleared frames are always closed outside the lock to prevent memory leaks
 * and avoid stalling concurrent producers or consumers during buffer release.
 */
class ZslFrameBuffer(private val maxCapacity: Int = 8) {
    init {
        require(maxCapacity > 0) { "maxCapacity must be positive, got $maxCapacity" }
    }

    private val buffer = ArrayDeque<ImageProxy>(maxCapacity)
    private val lock = ReentrantLock()

    fun enqueue(image: ImageProxy) {
        val evicted: MutableList<ImageProxy> = mutableListOf()
        lock.withLock {
            while (buffer.size >= maxCapacity) {
                evicted.add(buffer.removeFirst())
            }
            buffer.addLast(image)
        }
        evicted.forEach { it.close() }
    }

    fun snapshotFrames(count: Int): List<ImageProxy> {
        if (count <= 0) return emptyList()
        return lock.withLock {
            val takeCount = minOf(count, buffer.size)
            val result = ArrayList<ImageProxy>(takeCount)
            repeat(takeCount) {
                result.add(buffer.removeLast())
            }
            result.reverse() // Ordered chronologically by timestamp
            result
        }
    }

    fun clear() {
        val toClose: List<ImageProxy> = lock.withLock {
            if (buffer.isEmpty()) return
            ArrayList<ImageProxy>(buffer.size).also { list ->
                while (buffer.isNotEmpty()) {
                    list.add(buffer.removeFirst())
                }
            }
        }
        toClose.forEach { it.close() }
    }
}
