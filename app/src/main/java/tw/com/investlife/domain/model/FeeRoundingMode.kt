package tw.com.investlife.domain.model

import java.math.RoundingMode

/**
 * 券商手續費尾數進位模式
 */
enum class FeeRoundingMode {
    FLOOR,
    HALF_UP,
    CEILING;

    fun toJavaRoundingMode(): RoundingMode = when (this) {
        FLOOR -> RoundingMode.FLOOR
        HALF_UP -> RoundingMode.HALF_UP
        CEILING -> RoundingMode.CEILING
    }
}
