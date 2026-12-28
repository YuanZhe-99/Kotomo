package com.yuanzhe.kotomo.dictionary

import java.io.Closeable
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.IOException
import java.util.PriorityQueue

/** Sorts UTF-8 keys and numeric payloads in bounded runs for large dictionaries. Only used by the IO worker. */
internal class SortedRuns(private val work: File, private val batch: Int = 32768) : Closeable {
    /** Orders bytes identically to JapaneseDict's on-disk search, including supplementary characters. */
    private class Item(val key: ByteArray, val number: Double) : Comparable<Item> {
        override fun compareTo(other: Item): Int {
            val b = other.key
            for (i in 0 until minOf(key.size, b.size)) {
                val diff = (key[i].toInt() and 255) - (b[i].toInt() and 255)
                if (diff != 0) return diff
            }
            val length = key.size - b.size
            return if (length == 0) number.compareTo(other.number) else length
        }
    }

    private val pending = ArrayList<Item>()
    private val files = ArrayList<File>()
    private var bytes = 0

    /** Adds one key with its frequency or record offset, spilling before the next batch. */
    fun add(key: String, number: Double) {
        val encoded = key.toByteArray()
        if (encoded.size !in 1..65535) throw IOException("Invalid dictionary key size")
        pending += Item(encoded, number)
        bytes += encoded.size
        if (pending.size >= batch || bytes >= 4 * 1024 * 1024) flush()
    }

    /** Writes a sorted run with explicit entry and key lengths so truncation is never treated as EOF. */
    private fun flush() {
        if (pending.isEmpty()) return
        if (files.size >= 192) throw IOException("Too many dictionary runs")
        work.mkdirs()
        val file = File.createTempFile("run-", ".bin", work)
        files += file
        pending.sort()
        DataOutputStream(file.outputStream().buffered()).use { out ->
            out.writeInt(pending.size)
            for (item in pending) {
                out.writeShort(item.key.size)
                out.write(item.key)
                out.writeDouble(item.number)
            }
        }
        pending.clear()
        bytes = 0
    }

    /** Keeps just the next key in memory for each open run. */
    private class Cursor(val input: DataInputStream) {
        private var remaining = input.readInt()
        lateinit var item: Item

        /** Loads another record if the run contains one. */
        fun advance(): Boolean {
            if (remaining-- <= 0) return false
            item = Item(ByteArray(input.readUnsignedShort()).also(input::readFully), input.readDouble())
            return true
        }
    }

    /** Visits sorted pairs once, closing all streams even if conversion or installation is cancelled. */
    fun merge(accept: (ByteArray, Double) -> Unit) {
        if (files.isEmpty()) {
            pending.sort()
            pending.forEach { accept(it.key, it.number) }
            pending.clear()
            return
        }
        flush()
        val readers = ArrayList<DataInputStream>()
        val queue = PriorityQueue<Cursor>(compareBy { it.item })
        try {
            for (file in files) {
                val input = DataInputStream(file.inputStream().buffered())
                readers += input
                val cursor = Cursor(input)
                if (cursor.advance()) queue.add(cursor)
            }
            while (queue.isNotEmpty()) {
                val c = queue.remove()
                accept(c.item.key, c.item.number)
                if (c.advance()) queue.add(c)
            }
        } finally {
            readers.forEach { it.close() }
            close()
        }
    }

    /** Deletes only this sort's own temporary runs. */
    override fun close() {
        pending.clear()
        files.forEach(File::delete)
        files.clear()
    }
}
