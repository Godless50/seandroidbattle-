package ru.seabattle.lan.network

internal object EndpointVault {
    private val pA = intArrayOf(138, 137, 13, 101, 247, 110, 137, 148, 33, 116, 51, 80, 199, 115, 161, 230, 109, 3, 126, 123, 48, 7, 133, 23, 2, 177, 127, 51, 56, 107)
    private val mA = intArrayOf(72, 32, 129, 123, 145, 47, 119, 77, 151, 19, 125, 104, 133, 129, 52, 116, 29, 6, 66, 106, 200, 219, 7, 107, 91, 143, 109, 128, 142, 254)

    private val pB = intArrayOf(141, 14, 14, 180, 37, 17, 76, 138, 165, 251, 152, 5, 193, 132, 55, 186, 27, 80, 39, 218, 98, 95, 25, 205, 50, 148, 143, 231, 228, 22, 104, 67, 128, 30, 246, 191, 226, 16, 66, 117, 230, 161, 94, 71, 7)
    private val mB = intArrayOf(238, 74, 47, 190, 201, 239, 138, 171, 251, 194, 142, 194, 111, 28, 21, 232, 110, 162, 247, 63, 254, 46, 65, 241, 208, 72, 54, 121, 150, 5, 104, 181, 66, 225, 111, 192, 188, 16, 174, 169, 87, 54, 34, 119, 4)

    private val pC = intArrayOf(85, 226, 139, 71, 122, 89, 56, 100, 13, 194, 183, 207, 251, 53, 147, 34, 242, 205, 179, 230, 218, 255, 98, 30, 244, 128, 195, 1, 42, 56, 160)
    private val mC = intArrayOf(145, 92, 190, 62, 6, 81, 227, 237, 162, 141, 167, 236, 217, 159, 88, 146, 205, 150, 174, 165, 34, 107, 182, 109, 153, 226, 210, 213, 221, 170, 233)

    private val pD = intArrayOf(12, 20, 13, 50, 251, 128, 162, 138, 112, 117, 209, 209, 196, 128, 246, 253, 123, 25, 251, 126, 28, 222, 153, 75, 121, 128, 59, 193, 215, 181)
    private val mD = intArrayOf(157, 126, 58, 42, 5, 8, 90, 89, 60, 82, 209, 36, 24, 46, 58, 189, 28, 5, 29, 233, 178, 185, 223, 101, 105, 98, 244, 77, 183, 176)

    private fun unpack(payload: IntArray, mask: IntArray, seed: Int): String {
        val out = ByteArray(payload.size)
        for (i in payload.indices) {
            val salt = (i * 37 + seed * 13) and 0xFF
            out[i] = ((payload[i] xor mask[i] xor salt) and 0xFF).toByte()
        }
        return String(out, Charsets.UTF_8)
    }

    fun wsEndpoint(): String = unpack(pA, mA, 73)
    fun leaderboardEndpoint(): String = unpack(pB, mB, 119)
    fun clientKey(): String = unpack(pC, mC, 211)
    fun sharePageUrl(): String = unpack(pD, mD, 157)
}
