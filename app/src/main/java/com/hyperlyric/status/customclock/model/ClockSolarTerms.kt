package com.hyperlyric.status.customclock.model

import java.time.LocalDate
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/** Civil dates of the 24 crossings of the apparent solar longitude, in fixed UTC+8. */
internal object ClockSolarTerms {
    private const val J2000 = 10_957.5 // 2000-01-01 12:00 TT in days since 1970-01-01

    /** Index 0 is 小寒 (285°), index 23 is 冬至 (270°). Each month has two crossings. */
    fun date(year: Int, index: Int): LocalDate {
        val estimate = LocalDate.of(year, index / 2 + 1, if (index % 2 == 0) 6 else 21)
        var days = estimate.toEpochDay() - J2000
        val target = 285.0 + 15.0 * index
        // The Sun moves about 0.986°/day. Wrap the error across 0° at the March equinox.
        repeat(4) {
            days += Math.IEEEremainder(target - longitude(days), 360.0) / 0.985647
        }
        val localDay = J2000 + days + 8.0 / 24.0 - deltaT(year) / 86_400.0
        return LocalDate.ofEpochDay(floor(localDay).toLong())
    }

    // Approximate TT − UT in seconds. Decadal samples from 1900, projections after 2020.
    private val deltaSeconds = doubleArrayOf(
        -2.8, 10.4, 21.2, 24.0, 24.4, 29.1, 33.2, 40.2, 50.5, 56.9,
        63.8, 66.1, 69.4, 70.0, 80.0, 93.0, 113.0, 135.0, 157.0, 179.0, 203.0
    )

    private fun deltaT(year: Int): Double {
        if (year !in 1900..2100) {
            val centuries = (year - 1820.0) / 100.0
            return 32 * centuries * centuries - 20
        }
        val decade = ((year - 1900) / 10).coerceAtMost(deltaSeconds.lastIndex - 1)
        val fraction = (year - 1900) / 10.0 - decade
        return deltaSeconds[decade] * (1 - fraction) + deltaSeconds[decade + 1] * fraction
    }

    private fun longitude(days: Double): Double {
        val t = days / 365_250.0 // Julian millennia
        var earth = 0.0
        for (order in series.indices.reversed()) {
            val terms = series[order]
            var sum = 0.0
            for (i in terms.indices step 3) {
                sum += terms[i] * cos(terms[i + 1] + terms[i + 2] * t)
            }
            earth = earth * t + sum
        }
        val sun = Math.toDegrees(earth / 1e8) + 180.0
        val centuries = 10.0 * t
        val node = Math.toRadians(125.04452 - 1934.136261 * centuries)
        val meanSun = Math.toRadians(280.4665 + 36000.7698 * centuries)
        val meanMoon = Math.toRadians(218.3165 + 481267.8813 * centuries)
        val nutation = -17.20 * sin(node) - 1.32 * sin(2 * meanSun) -
            0.23 * sin(2 * meanMoon) + 0.21 * sin(2 * node)
        val anomaly = Math.toRadians(357.52911 + 35999.05029 * centuries)
        val radius = 1.00014 - 0.01671 * cos(anomaly) - 0.00014 * cos(2 * anomaly)
        // Nutation, aberration and the correction to the FK5 frame, all in arcseconds.
        return sun + (nutation - 20.4898 / radius - 0.09033) / 3600.0
    }

    // Truncated VSOP87D Earth longitude (Meeus, Astronomical Algorithms, table 32.A).
    // Orders L0..L5 contain triples A, B, C for A cos(B + C t), in 10⁻⁸ radians.
    private val series = arrayOf(
        doubleArrayOf(
            175347046.0, 0.0, 0.0, 3341656.0, 4.6692568, 6283.0758500, 34894.0, 4.62610, 12566.15170,
            3497.0, 2.7441, 5753.3849, 3418.0, 2.8289, 3.5231, 3136.0, 3.6277, 77713.7715,
            2676.0, 4.4181, 7860.4194, 2343.0, 6.1352, 3930.2097, 1324.0, 0.7425, 11506.7698,
            1273.0, 2.0371, 529.6910, 1199.0, 1.1096, 1577.3435, 990.0, 5.233, 5884.927,
            902.0, 2.045, 26.298, 857.0, 3.508, 398.149, 780.0, 1.179, 5223.694,
            753.0, 2.533, 5507.553, 505.0, 4.583, 18849.228, 492.0, 4.205, 775.523,
            357.0, 2.920, 0.067, 317.0, 5.849, 11790.629, 284.0, 1.899, 796.298,
            271.0, 0.315, 10977.079, 243.0, 0.345, 5486.778, 206.0, 4.806, 2544.314,
            205.0, 1.869, 5573.143, 202.0, 2.458, 6069.777, 156.0, 0.833, 213.299,
            132.0, 3.411, 2942.463, 126.0, 1.083, 20.775, 115.0, 0.645, 0.980,
            103.0, 0.636, 4694.003, 102.0, 0.976, 15720.839, 102.0, 4.267, 7.114,
            99.0, 6.21, 2146.17, 98.0, 0.68, 155.42, 86.0, 5.98, 161000.69,
            85.0, 1.30, 6275.96, 85.0, 3.67, 71430.70, 80.0, 1.81, 17260.15,
            79.0, 3.04, 12036.46, 75.0, 1.76, 5088.63, 74.0, 3.50, 3154.69,
            74.0, 4.68, 801.82, 70.0, 0.83, 9437.76, 62.0, 3.98, 8827.39,
            61.0, 1.82, 7084.90, 57.0, 2.78, 6286.60, 56.0, 4.39, 14143.50,
            56.0, 3.47, 6279.55, 52.0, 0.19, 12139.55, 52.0, 1.33, 1748.02,
            51.0, 0.28, 5856.48, 49.0, 0.49, 1194.45, 41.0, 5.37, 8429.24,
            41.0, 2.40, 19651.05, 39.0, 6.17, 10447.39, 37.0, 6.04, 10213.29,
            37.0, 2.57, 1059.38, 36.0, 1.71, 2352.87, 36.0, 1.78, 6812.77,
            33.0, 0.59, 17789.85, 30.0, 0.44, 83996.85, 30.0, 2.74, 1349.87,
            25.0, 3.16, 4690.48
        ),
        doubleArrayOf(
            628331966747.0, 0.0, 0.0, 206059.0, 2.678235, 6283.075850, 4303.0, 2.6351, 12566.1517,
            425.0, 1.590, 3.523, 119.0, 5.796, 26.298, 109.0, 2.966, 1577.344,
            93.0, 2.59, 18849.23, 72.0, 1.14, 529.69, 68.0, 1.87, 398.15,
            67.0, 4.41, 5507.55, 59.0, 2.89, 5223.69, 56.0, 2.17, 155.42,
            45.0, 0.40, 796.30, 36.0, 0.47, 775.52, 29.0, 2.65, 7.11,
            21.0, 5.34, 0.98, 19.0, 1.85, 5486.78, 19.0, 4.97, 213.30,
            17.0, 2.99, 6275.96, 16.0, 0.03, 2544.31, 16.0, 1.43, 2146.17,
            15.0, 1.21, 10977.08, 12.0, 2.83, 1748.02, 12.0, 3.26, 5088.63,
            12.0, 5.27, 1194.45, 12.0, 2.08, 4694.00, 11.0, 0.77, 553.57,
            10.0, 1.30, 6286.60, 10.0, 4.24, 1349.87, 9.0, 2.70, 242.73,
            9.0, 5.64, 951.72, 8.0, 5.30, 2352.87, 6.0, 2.65, 9437.76,
            6.0, 4.67, 4690.48
        ),
        doubleArrayOf(
            52919.0, 0.0, 0.0, 8720.0, 1.0721, 6283.0758, 309.0, 0.867, 12566.152,
            27.0, 0.05, 3.52, 16.0, 5.19, 26.30, 16.0, 3.68, 155.42,
            10.0, 0.76, 18849.23, 9.0, 2.06, 77713.77, 7.0, 0.83, 775.52,
            5.0, 4.66, 1577.34, 4.0, 1.03, 7.11, 4.0, 3.44, 5573.14,
            3.0, 5.14, 796.30, 3.0, 6.05, 5507.55, 3.0, 1.19, 242.73,
            3.0, 6.12, 529.69, 3.0, 0.31, 398.15, 3.0, 2.28, 553.57,
            2.0, 4.38, 5223.69, 2.0, 3.75, 0.98
        ),
        doubleArrayOf(
            289.0, 5.844, 6283.076, 35.0, 0.0, 0.0, 17.0, 5.49, 12566.15,
            3.0, 5.20, 155.42, 1.0, 4.72, 3.52, 1.0, 5.30, 18849.23, 1.0, 5.97, 242.73
        ),
        doubleArrayOf(114.0, 3.142, 0.0, 8.0, 4.13, 6283.08, 1.0, 3.84, 12566.15),
        doubleArrayOf(1.0, 3.14, 0.0)
    )
}
