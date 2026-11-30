package com.competra.domain.diary.fileimport

/**
 * Минимальный декодер FIT (Flexible and Interoperable Data Transfer, Garmin) без SDK: формат открыт, а для дневника
 * нужна малая часть — сообщения `file_id`, `session`, `lap` и `record`.
 *
 * Поддерживается: заголовок 12 и 14 байт, несколько FIT подряд в одном файле, определения little- и big-endian,
 * сжатые заголовки времени, поля разработчика (пропускаются), массивы (берётся первый элемент). CRC не проверяется:
 * часы, выключенные посреди записи, оставляют обрезанный файл — из него берётся всё, что прочиталось.
 *
 * Порт телефонного декодера — competra-android `domain/diary/fileimport/FitDecoder.kt`; меняешь один — поменяй второй.
 */
internal object FitDecoder {

    const val MESSAGE_FILE_ID = 0
    const val MESSAGE_SESSION = 18
    const val MESSAGE_LAP = 19
    const val MESSAGE_RECORD = 20

    /** Поле времени во всех сообщениях. */
    const val FIELD_TIMESTAMP = 253

    /** Начало отсчёта FIT (1989-12-31 00:00:00 UTC) в секундах Unix. */
    private const val FIT_EPOCH_OFFSET_SECONDS = 631_065_600L

    /** Время FIT (секунды от эпохи FIT) → Unix ms. */
    fun toUnixMs(fitSeconds: Long): Long = (fitSeconds + FIT_EPOCH_OFFSET_SECONDS) * 1000L

    /** Файл начинается с заголовка FIT (`.FIT` в байтах 8–11). */
    fun isFit(bytes: ByteArray): Boolean = isHeaderAt(bytes, 0)

    private fun isHeaderAt(bytes: ByteArray, pos: Int): Boolean {
        if (pos + 12 > bytes.size) return false
        val headerSize = bytes[pos].toInt() and 0xFF
        if (headerSize != 12 && headerSize != 14) return false
        return bytes[pos + 8] == '.'.code.toByte() && bytes[pos + 9] == 'F'.code.toByte() &&
            bytes[pos + 10] == 'I'.code.toByte() && bytes[pos + 11] == 'T'.code.toByte()
    }

    /** Сообщение, которое передаётся в обработчик; значения действительны только внутри вызова. */
    class Message internal constructor(private val values: LongArray, private val present: BooleanArray) {
        /** Глобальный номер сообщения ([MESSAGE_RECORD] и т. п.). */
        var global: Int = 0
            internal set
        internal val strings = HashMap<Int, String>()

        /** Целое значение поля; `null` — поля нет или значение «недействительно» по правилам FIT. */
        fun long(field: Int): Long? = if (present[field]) values[field] else null

        /** [long] как Int. */
        fun int(field: Int): Int? = long(field)?.toInt()

        /** Строковое поле. */
        fun string(field: Int): String? = strings[field]
    }

    private class FieldDef(val num: Int, val size: Int, val baseType: Int)

    private class Definition(val global: Int, val bigEndian: Boolean, val fields: Array<FieldDef>, val developerBytes: Int)

    /**
     * Читает все сообщения [wanted] по порядку и отдаёт их в [handler].
     *
     * @return `false` — это не FIT или первое же сообщение не прочиталось.
     */
    fun decode(bytes: ByteArray, wanted: Set<Int>, handler: (Message) -> Unit): Boolean {
        if (!isFit(bytes)) return false
        var pos = 0
        var decodedAny = false
        while (isHeaderAt(bytes, pos)) {
            val headerSize = bytes[pos].toInt() and 0xFF
            val dataSize = readUInt(bytes, pos + 4, 4, bigEndian = false)
            val dataStart = pos + headerSize
            val dataEnd = minOf(dataStart.toLong() + dataSize, bytes.size.toLong()).toInt()
            if (decodeData(bytes, dataStart, dataEnd, wanted, handler)) decodedAny = true
            pos = (dataStart.toLong() + dataSize + 2).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()
        }
        return decodedAny
    }

    private fun decodeData(bytes: ByteArray, start: Int, end: Int, wanted: Set<Int>, handler: (Message) -> Unit): Boolean {
        val definitions = arrayOfNulls<Definition>(16)
        val values = LongArray(256)
        val present = BooleanArray(256)
        val message = Message(values, present)
        var lastTimestamp = 0L
        var pos = start
        var any = false
        while (pos < end) {
            val header = bytes[pos].toInt() and 0xFF
            pos++
            if (header and 0x80 != 0) {
                // Сжатый заголовок времени: младшие 5 бит — секунды к последней метке времени.
                val local = (header shr 5) and 0x03
                val offset = (header and 0x1F).toLong()
                var timestamp = (lastTimestamp and 0xFFFFFFE0L) + offset
                if (offset < (lastTimestamp and 0x1FL)) timestamp += 0x20
                lastTimestamp = timestamp
                val definition = definitions[local] ?: return any
                pos = readMessage(bytes, pos, end, definition, values, present, message, wanted) ?: return any
                if (definition.global in wanted) {
                    if (!present[FIELD_TIMESTAMP]) {
                        values[FIELD_TIMESTAMP] = timestamp
                        present[FIELD_TIMESTAMP] = true
                    }
                    handler(message)
                    any = true
                }
            } else if (header and 0x40 != 0) {
                val local = header and 0x0F
                val hasDeveloperFields = header and 0x20 != 0
                if (pos + 5 > end) return any
                val bigEndian = (bytes[pos + 1].toInt() and 0xFF) == 1
                val global = readUInt(bytes, pos + 2, 2, bigEndian).toInt()
                val count = bytes[pos + 4].toInt() and 0xFF
                pos += 5
                if (pos + count * 3 > end) return any
                val fields = Array(count) { i ->
                    val at = pos + i * 3
                    FieldDef(bytes[at].toInt() and 0xFF, bytes[at + 1].toInt() and 0xFF, bytes[at + 2].toInt() and 0xFF)
                }
                pos += count * 3
                var developerBytes = 0
                if (hasDeveloperFields) {
                    if (pos + 1 > end) return any
                    val developerCount = bytes[pos].toInt() and 0xFF
                    pos++
                    if (pos + developerCount * 3 > end) return any
                    for (i in 0 until developerCount) developerBytes += bytes[pos + i * 3 + 1].toInt() and 0xFF
                    pos += developerCount * 3
                }
                definitions[local] = Definition(global, bigEndian, fields, developerBytes)
            } else {
                val definition = definitions[header and 0x0F] ?: return any
                pos = readMessage(bytes, pos, end, definition, values, present, message, wanted) ?: return any
                if (present[FIELD_TIMESTAMP]) lastTimestamp = values[FIELD_TIMESTAMP]
                if (definition.global in wanted) {
                    handler(message)
                    any = true
                }
            }
        }
        return any
    }

    /** Читает данные сообщения; `null` — сообщение обрезано концом файла. */
    private fun readMessage(
        bytes: ByteArray,
        start: Int,
        end: Int,
        definition: Definition,
        values: LongArray,
        present: BooleanArray,
        message: Message,
        wanted: Set<Int>
    ): Int? {
        java.util.Arrays.fill(present, false)
        message.strings.clear()
        message.global = definition.global
        val keep = definition.global in wanted
        var pos = start
        for (field in definition.fields) {
            if (pos + field.size > end) return null
            if (keep || field.num == FIELD_TIMESTAMP) {
                val base = field.baseType and 0x1F
                if (base == BASE_STRING) {
                    if (keep) readString(bytes, pos, field.size)?.let { message.strings[field.num] = it }
                } else {
                    val value = readValue(bytes, pos, field.size, base, definition.bigEndian)
                    if (value != null) {
                        values[field.num] = value
                        present[field.num] = true
                    }
                }
            }
            pos += field.size
        }
        if (pos + definition.developerBytes > end) return null
        return pos + definition.developerBytes
    }

    private fun readString(bytes: ByteArray, pos: Int, size: Int): String? {
        var length = 0
        while (length < size && bytes[pos + length] != 0.toByte()) length++
        if (length == 0) return null
        return String(bytes, pos, length, Charsets.UTF_8).trim().takeIf { it.isNotEmpty() }
    }

    /** Значение базового типа; недействительное по правилам FIT и числа с плавающей точкой — `null`. */
    private fun readValue(bytes: ByteArray, pos: Int, size: Int, base: Int, bigEndian: Boolean): Long? {
        val typeSize = BASE_SIZES.getOrNull(base) ?: return null
        if (size < typeSize) return null
        return when (base) {
            BASE_ENUM, BASE_UINT8, BASE_BYTE -> readUInt(bytes, pos, 1, bigEndian).takeIf { it != 0xFFL }
            BASE_UINT8Z -> readUInt(bytes, pos, 1, bigEndian).takeIf { it != 0L }
            BASE_SINT8 -> bytes[pos].toLong().takeIf { it != 0x7FL }
            BASE_SINT16 -> readUInt(bytes, pos, 2, bigEndian).toShort().toLong().takeIf { it != 0x7FFFL }
            BASE_UINT16 -> readUInt(bytes, pos, 2, bigEndian).takeIf { it != 0xFFFFL }
            BASE_UINT16Z -> readUInt(bytes, pos, 2, bigEndian).takeIf { it != 0L }
            BASE_SINT32 -> readUInt(bytes, pos, 4, bigEndian).toInt().toLong().takeIf { it != 0x7FFFFFFFL }
            BASE_UINT32 -> readUInt(bytes, pos, 4, bigEndian).takeIf { it != 0xFFFFFFFFL }
            BASE_UINT32Z -> readUInt(bytes, pos, 4, bigEndian).takeIf { it != 0L }
            BASE_SINT64 -> readUInt(bytes, pos, 8, bigEndian).takeIf { it != Long.MAX_VALUE }
            BASE_UINT64 -> readUInt(bytes, pos, 8, bigEndian).takeIf { it != -1L }
            BASE_UINT64Z -> readUInt(bytes, pos, 8, bigEndian).takeIf { it != 0L }
            else -> null
        }
    }

    /** Беззнаковое целое из [size] байт (для 8 байт — как есть, со знаком Long). */
    private fun readUInt(bytes: ByteArray, pos: Int, size: Int, bigEndian: Boolean): Long {
        var result = 0L
        for (i in 0 until size) {
            val b = bytes[if (bigEndian) pos + i else pos + size - 1 - i].toLong() and 0xFF
            result = (result shl 8) or b
        }
        return result
    }

    private const val BASE_ENUM = 0
    private const val BASE_SINT8 = 1
    private const val BASE_UINT8 = 2
    private const val BASE_SINT16 = 3
    private const val BASE_UINT16 = 4
    private const val BASE_SINT32 = 5
    private const val BASE_UINT32 = 6
    private const val BASE_STRING = 7
    private const val BASE_UINT8Z = 10
    private const val BASE_UINT16Z = 11
    private const val BASE_UINT32Z = 12
    private const val BASE_BYTE = 13
    private const val BASE_SINT64 = 14
    private const val BASE_UINT64 = 15
    private const val BASE_UINT64Z = 16

    /** Размеры базовых типов по номеру (0x00…0x10): enum, sint8, uint8, sint16, uint16, sint32, uint32, string, float32, float64, uint8z, uint16z, uint32z, byte, sint64, uint64, uint64z. */
    private val BASE_SIZES = intArrayOf(1, 1, 1, 2, 2, 4, 4, 1, 4, 8, 1, 2, 4, 1, 8, 8, 8).toList()
}
