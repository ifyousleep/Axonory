package com.ifyou.axonory.storage

private fun words(hex: String) = hex.trim().split(Regex("\\s+")).map { it.hexToInt() }.toIntArray()

/** The constants of FIPS 180-4. */
private val START = words(
    """
    6a09e667 bb67ae85 3c6ef372 a54ff53a 510e527f 9b05688c 1f83d9ab 5be0cd19
    """,
)
private val ROUNDS = words(
    """
    428a2f98 71374491 b5c0fbcf e9b5dba5 3956c25b 59f111f1 923f82a4 ab1c5ed5
    d807aa98 12835b01 243185be 550c7dc3 72be5d74 80deb1fe 9bdc06a7 c19bf174
    e49b69c1 efbe4786 0fc19dc6 240ca1cc 2de92c6f 4a7484aa 5cb0a9dc 76f988da
    983e5152 a831c66d b00327c8 bf597fc7 c6e00bf3 d5a79147 06ca6351 14292967
    27b70a85 2e1b2138 4d2c6dfc 53380d13 650a7354 766a0abb 81c2c92e 92722c85
    a2bfe8a1 a81a664b c24b8b70 c76c51a3 d192e819 d6990624 f40e3585 106aa070
    19a4c116 1e376c08 2748774c 34b0bcb5 391c0cb3 4ed8aa4a 5b9cca4f 682e6ff3
    748f82ee 78a5636f 84c87814 8cc70208 90befffa a4506ceb bef9a3f7 c67178f2
    """,
)

private const val BLOCK = 64

/** The SHA-256 of bytes in lowercase hex. The storage ports only know the digest of a text,
 * and a backup is checked before there is a storage that could be asked. */
internal fun sha256(bytes: ByteArray): String {
    val state = START.copyOf()
    val schedule = IntArray(BLOCK)
    val whole = bytes.size / BLOCK * BLOCK
    for (at in 0 until whole step BLOCK) mix(state, schedule, bytes, at)
    // The rest, one set bit and the length in bits fill one or two more blocks.
    val rest = bytes.size - whole
    val tail = ByteArray(if (rest < BLOCK - 8) BLOCK else 2 * BLOCK)
    bytes.copyInto(tail, 0, whole)
    tail[rest] = 0x80.toByte()
    val bits = bytes.size * 8L
    for (i in 0 until 8) tail[tail.size - 1 - i] = (bits ushr (8 * i)).toByte()
    for (at in tail.indices step BLOCK) mix(state, schedule, tail, at)
    return state.joinToString("") { it.toHexString() }
}

private fun mix(state: IntArray, w: IntArray, bytes: ByteArray, at: Int) {
    for (i in 0 until 16) {
        val from = at + 4 * i
        w[i] = (bytes[from].toInt() shl 24) or ((bytes[from + 1].toInt() and 0xff) shl 16) or
            ((bytes[from + 2].toInt() and 0xff) shl 8) or (bytes[from + 3].toInt() and 0xff)
    }
    for (i in 16 until BLOCK) {
        val near = w[i - 2]
        val far = w[i - 15]
        w[i] = w[i - 16] + w[i - 7] + (far.rotateRight(7) xor far.rotateRight(18) xor (far ushr 3)) +
            (near.rotateRight(17) xor near.rotateRight(19) xor (near ushr 10))
    }
    var a = state[0]
    var b = state[1]
    var c = state[2]
    var d = state[3]
    var e = state[4]
    var f = state[5]
    var g = state[6]
    var h = state[7]
    for (i in 0 until BLOCK) {
        val one = h + (e.rotateRight(6) xor e.rotateRight(11) xor e.rotateRight(25)) + ((e and f) xor (e.inv() and g)) + ROUNDS[i] + w[i]
        val two = (a.rotateRight(2) xor a.rotateRight(13) xor a.rotateRight(22)) + ((a and b) xor (a and c) xor (b and c))
        h = g
        g = f
        f = e
        e = d + one
        d = c
        c = b
        b = a
        a = one + two
    }
    state[0] += a
    state[1] += b
    state[2] += c
    state[3] += d
    state[4] += e
    state[5] += f
    state[6] += g
    state[7] += h
}
