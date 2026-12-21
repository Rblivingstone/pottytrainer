package app.pottytrainer.report

import kotlin.math.abs
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * A small statistics toolkit for the monthly report, in plain Kotlin (no
 * libraries): distribution functions for p-values, logistic/Poisson GLMs and
 * OLS with full inference, Shewhart control charts, Kaplan-Meier, Wilson
 * intervals, two-proportion tests and AUC. Pure and unit-tested.
 */
object Stats {

    // ------------------------------------------------------------ special functions

    private val LANCZOS = doubleArrayOf(
        0.99999999999980993, 676.5203681218851, -1259.1392167224028, 771.32342877765313,
        -176.61502916214059, 12.507343278686905, -0.13857109526572012,
        9.9843695780195716e-6, 1.5056327351493116e-7,
    )

    fun lnGamma(x: Double): Double {
        if (x < 0.5) return ln(Math.PI / kotlin.math.sin(Math.PI * x)) - lnGamma(1 - x)
        val z = x - 1
        var a = LANCZOS[0]
        val t = z + 7.5
        for (i in 1 until 9) a += LANCZOS[i] / (z + i)
        return 0.5 * ln(2 * Math.PI) + (z + 0.5) * ln(t) - t + ln(a)
    }

    /** Regularized lower incomplete gamma P(a, x). */
    fun gammaP(a: Double, x: Double): Double = if (x <= 0) 0.0 else 1 - gammaQ(a, x)

    /** Regularized upper incomplete gamma Q(a, x). */
    fun gammaQ(a: Double, x: Double): Double {
        if (x <= 0) return 1.0
        val lnPrefix = -x + a * ln(x) - lnGamma(a)
        if (x < a + 1) {
            var sum = 1.0 / a
            var term = sum
            var ap = a
            for (n in 1..1000) {
                ap += 1
                term *= x / ap
                sum += term
                if (abs(term) < abs(sum) * 1e-15) break
            }
            return 1 - sum * exp(lnPrefix)
        }
        // Continued fraction (modified Lentz).
        var b = x + 1 - a
        var c = 1.0 / 1e-300
        var d = 1.0 / b
        var h = d
        for (i in 1..1000) {
            val an = -i * (i - a)
            b += 2
            d = an * d + b
            if (abs(d) < 1e-300) d = 1e-300
            c = b + an / c
            if (abs(c) < 1e-300) c = 1e-300
            d = 1 / d
            val del = d * c
            h *= del
            if (abs(del - 1) < 1e-15) break
        }
        return exp(lnPrefix) * h
    }

    /** Regularized incomplete beta I_x(a, b). */
    fun betaI(x: Double, a: Double, b: Double): Double {
        if (x <= 0) return 0.0
        if (x >= 1) return 1.0
        val lnFront = lnGamma(a + b) - lnGamma(a) - lnGamma(b) + a * ln(x) + b * ln(1 - x)
        return if (x < (a + 1) / (a + b + 2)) exp(lnFront) * betaCf(x, a, b) / a
        else 1 - exp(lnFront) * betaCf(1 - x, b, a) / b
    }

    private fun betaCf(x: Double, a: Double, b: Double): Double {
        val qab = a + b
        val qap = a + 1
        val qam = a - 1
        var c = 1.0
        var d = 1 - qab * x / qap
        if (abs(d) < 1e-300) d = 1e-300
        d = 1 / d
        var h = d
        for (m in 1..1000) {
            val m2 = 2 * m
            var aa = m * (b - m) * x / ((qam + m2) * (a + m2))
            d = 1 + aa * d
            if (abs(d) < 1e-300) d = 1e-300
            c = 1 + aa / c
            if (abs(c) < 1e-300) c = 1e-300
            d = 1 / d
            h *= d * c
            aa = -(a + m) * (qab + m) * x / ((a + m2) * (qap + m2))
            d = 1 + aa * d
            if (abs(d) < 1e-300) d = 1e-300
            c = 1 + aa / c
            if (abs(c) < 1e-300) c = 1e-300
            d = 1 / d
            val del = d * c
            h *= del
            if (abs(del - 1) < 1e-15) break
        }
        return h
    }

    /** P(Z > z) for a standard normal. */
    fun normalSf(z: Double): Double =
        if (z >= 0) 0.5 * gammaQ(0.5, z * z / 2) else 1 - 0.5 * gammaQ(0.5, z * z / 2)

    fun normalCdf(z: Double): Double = 1 - normalSf(z)

    /** Standard normal quantile (Acklam's algorithm, |error| < 1.2e-9 after one Newton step). */
    fun normalQuantile(p: Double): Double {
        require(p > 0 && p < 1)
        val a = doubleArrayOf(-3.969683028665376e+01, 2.209460984245205e+02, -2.759285104469687e+02,
            1.383577518672690e+02, -3.066479806614716e+01, 2.506628277459239e+00)
        val b = doubleArrayOf(-5.447609879822406e+01, 1.615858368580409e+02, -1.556989798598866e+02,
            6.680131188771972e+01, -1.328068155288572e+01)
        val c = doubleArrayOf(-7.784894002430293e-03, -3.223964580411365e-01, -2.400758277161838e+00,
            -2.549732539343734e+00, 4.374664141464968e+00, 2.938163982698783e+00)
        val d = doubleArrayOf(7.784695709041462e-03, 3.224671290700398e-01, 2.445134137142996e+00,
            3.754408661907416e+00)
        val x = when {
            p < 0.02425 -> {
                val q = sqrt(-2 * ln(p))
                (((((c[0] * q + c[1]) * q + c[2]) * q + c[3]) * q + c[4]) * q + c[5]) /
                    ((((d[0] * q + d[1]) * q + d[2]) * q + d[3]) * q + 1)
            }
            p > 1 - 0.02425 -> {
                val q = sqrt(-2 * ln(1 - p))
                -(((((c[0] * q + c[1]) * q + c[2]) * q + c[3]) * q + c[4]) * q + c[5]) /
                    ((((d[0] * q + d[1]) * q + d[2]) * q + d[3]) * q + 1)
            }
            else -> {
                val q = p - 0.5
                val r = q * q
                (((((a[0] * r + a[1]) * r + a[2]) * r + a[3]) * r + a[4]) * r + a[5]) * q /
                    (((((b[0] * r + b[1]) * r + b[2]) * r + b[3]) * r + b[4]) * r + 1)
            }
        }
        val e = normalCdf(x) - p
        val u = e * sqrt(2 * Math.PI) * exp(x * x / 2)
        return x - u / (1 + x * u / 2)
    }

    /** P(T > t) for Student's t with [df] degrees of freedom. */
    fun tSf(t: Double, df: Double): Double {
        val tail = 0.5 * betaI(df / (df + t * t), df / 2, 0.5)
        return if (t >= 0) tail else 1 - tail
    }

    fun tQuantile(p: Double, df: Double): Double {
        var lo = -1e3
        var hi = 1e3
        repeat(200) {
            val mid = (lo + hi) / 2
            if (1 - tSf(mid, df) < p) lo = mid else hi = mid
        }
        return (lo + hi) / 2
    }

    fun chi2Sf(x: Double, k: Double): Double = if (x <= 0) 1.0 else gammaQ(k / 2, x / 2)

    fun fSf(f: Double, d1: Double, d2: Double): Double =
        if (f <= 0) 1.0 else betaI(d2 / (d2 + d1 * f), d2 / 2, d1 / 2)

    // ---------------------------------------------------------------- linear algebra

    /** Inverse of a small square matrix by Gauss-Jordan with partial pivoting (pseudo-safe). */
    fun inverse(m: Array<DoubleArray>): Array<DoubleArray> {
        val n = m.size
        val a = Array(n) { i -> DoubleArray(2 * n) { j -> if (j < n) m[i][j] else if (j - n == i) 1.0 else 0.0 } }
        for (col in 0 until n) {
            var piv = col
            for (r in col + 1 until n) if (abs(a[r][col]) > abs(a[piv][col])) piv = r
            val tmp = a[col]; a[col] = a[piv]; a[piv] = tmp
            val pv = a[col][col].let { if (abs(it) < 1e-12) (if (it < 0) -1e-12 else 1e-12) else it }
            for (j in 0 until 2 * n) a[col][j] /= pv
            for (r in 0 until n) if (r != col) {
                val f = a[r][col]
                if (f != 0.0) for (j in 0 until 2 * n) a[r][j] -= f * a[col][j]
            }
        }
        return Array(n) { i -> DoubleArray(n) { j -> a[i][j + n] } }
    }

    private fun mulVec(m: Array<DoubleArray>, v: DoubleArray) = DoubleArray(m.size) { i ->
        var s = 0.0
        for (j in v.indices) s += m[i][j] * v[j]
        s
    }

    // ---------------------------------------------------------------- models

    enum class Family { LOGISTIC, POISSON, OLS }

    data class Term(val name: String, val coef: Double, val se: Double, val stat: Double, val p: Double,
                    val low: Double, val high: Double) {
        /** exp(coef) and its interval: odds ratio (logistic) or rate ratio (Poisson). */
        val ratio get() = exp(coef)
        val ratioLow get() = exp(low)
        val ratioHigh get() = exp(high)
    }

    data class Fit(
        val family: Family,
        val terms: List<Term>,
        val n: Int,
        val dfResid: Int,
        val logLik: Double = Double.NaN,
        val logLikNull: Double = Double.NaN,
        val lrChi2: Double = Double.NaN,
        val lrP: Double = Double.NaN,
        val pseudoR2: Double = Double.NaN,
        val auc: Double = Double.NaN,
        val dispersion: Double = Double.NaN,
        val r2: Double = Double.NaN,
        val adjR2: Double = Double.NaN,
        val fStat: Double = Double.NaN,
        val fP: Double = Double.NaN,
        val sigma: Double = Double.NaN,
        val converged: Boolean = true,
    ) {
        val aic: Double get() = 2 * terms.size - 2 * logLik
        fun term(name: String) = terms.first { it.name == name }
    }

    /**
     * Logistic or Poisson regression by Newton/IRLS with step halving. [x] rows
     * exclude the intercept (added here). A tiny ridge keeps estimates finite
     * under separation, which is common with a month of data.
     */
    fun glm(
        names: List<String>, x: List<DoubleArray>, y: DoubleArray, family: Family,
        offset: DoubleArray? = null, ridge: Double = 1e-3,
    ): Fit {
        require(family != Family.OLS)
        val n = y.size
        val d = names.size + 1
        val rows = x.map { doubleArrayOf(1.0, *it) }
        val off = offset ?: DoubleArray(n)
        val pen = DoubleArray(d) { if (it == 0) 0.0 else ridge }

        fun eta(w: DoubleArray, i: Int): Double {
            var s = off[i]
            for (j in 0 until d) s += rows[i][j] * w[j]
            return s
        }
        fun mean(e: Double) = if (family == Family.LOGISTIC) 1 / (1 + exp(-e)) else exp(min(e, 50.0))
        fun logLik(w: DoubleArray, k: Int = d, penalize: Boolean = true): Double {
            var ll = 0.0
            for (i in 0 until n) {
                var e = off[i]
                for (j in 0 until k) e += rows[i][j] * w[j]
                ll += if (family == Family.LOGISTIC) y[i] * e - softplus(e)
                else y[i] * e - exp(min(e, 50.0)) - lnGamma(y[i] + 1)
            }
            if (penalize) for (j in 0 until k) ll -= 0.5 * pen[j] * w[j] * w[j]
            return ll
        }

        fun fit(k: Int, w0: DoubleArray): Pair<DoubleArray, Boolean> {
            val w = w0.copyOf(k)
            var current = logLik(w, k)
            var converged = false
            for (iter in 0 until 100) {
                val grad = DoubleArray(k)
                val info = Array(k) { DoubleArray(k) }
                for (i in 0 until n) {
                    var e = off[i]
                    for (j in 0 until k) e += rows[i][j] * w[j]
                    val mu = mean(e)
                    val wt = if (family == Family.LOGISTIC) mu * (1 - mu) else mu
                    for (a in 0 until k) {
                        grad[a] += rows[i][a] * (y[i] - mu)
                        for (b in 0..a) info[a][b] += rows[i][a] * rows[i][b] * wt
                    }
                }
                for (a in 0 until k) {
                    grad[a] -= pen[a] * w[a]
                    info[a][a] += pen[a] + 1e-10
                    for (b in 0 until a) info[b][a] = info[a][b]
                }
                val step = mulVec(inverse(info), grad)
                var t = 1.0
                var cand = current
                while (t > 1e-10) {
                    val trial = DoubleArray(k) { w[it] + t * step[it] }
                    cand = logLik(trial, k)
                    if (cand >= current - 1e-12) break
                    t /= 2
                }
                for (j in 0 until k) w[j] += t * step[j]
                val maxStep = step.maxOf { abs(it) } * t
                val improved = cand - current
                current = cand
                if (maxStep < 1e-8 || abs(improved) < 1e-10) {
                    converged = true
                    break
                }
            }
            return w to converged
        }

        val start = DoubleArray(d)
        val ySum = y.sum()
        start[0] = if (family == Family.LOGISTIC) {
            val r = (ySum / n).coerceIn(1e-6, 1 - 1e-6)
            ln(r / (1 - r))
        } else ln(max(ySum, 1e-6) / off.sumOf { exp(it) }.coerceAtLeast(1e-12))
        val (w, converged) = fit(d, start)
        val (w0, _) = fit(1, start)

        // Observed (= expected, canonical link) information at the estimate.
        val info = Array(d) { DoubleArray(d) }
        val linear = DoubleArray(n)
        for (i in 0 until n) {
            val e = eta(w, i)
            linear[i] = e - off[i]
            val mu = mean(e)
            val wt = if (family == Family.LOGISTIC) mu * (1 - mu) else mu
            for (a in 0 until d) for (b in 0 until d) info[a][b] += rows[i][a] * rows[i][b] * wt
        }
        for (a in 0 until d) info[a][a] += pen[a]
        val cov = inverse(info)
        val q = normalQuantile(0.975)
        val terms = (0 until d).map { j ->
            val se = sqrt(max(cov[j][j], 0.0))
            val z = if (se > 0) w[j] / se else 0.0
            Term(if (j == 0) "Intercept" else names[j - 1], w[j], se, z, 2 * normalSf(abs(z)), w[j] - q * se, w[j] + q * se)
        }
        val ll = logLik(w, d, penalize = false)
        val ll0 = logLik(w0, 1, penalize = false)
        val lr = max(0.0, 2 * (ll - ll0))
        val dispersion = if (family == Family.POISSON) {
            var pearson = 0.0
            for (i in 0 until n) {
                val mu = mean(eta(w, i))
                pearson += (y[i] - mu) * (y[i] - mu) / max(mu, 1e-12)
            }
            pearson / max(n - d, 1)
        } else Double.NaN
        return Fit(
            family = family, terms = terms, n = n, dfResid = n - d,
            logLik = ll, logLikNull = ll0, lrChi2 = lr,
            lrP = if (d > 1) chi2Sf(lr, (d - 1).toDouble()) else Double.NaN,
            pseudoR2 = if (ll0 < 0) 1 - ll / ll0 else Double.NaN,
            auc = if (family == Family.LOGISTIC) auc(linear, y.map { it > 0.5 }) else Double.NaN,
            dispersion = dispersion, converged = converged,
        )
    }

    private fun softplus(e: Double) = if (e > 0) e + ln(1 + exp(-e)) else ln(1 + exp(e))

    /** Ordinary least squares with t-tests, 95% CIs, R² and the overall F-test. */
    fun ols(names: List<String>, x: List<DoubleArray>, y: DoubleArray): Fit {
        val n = y.size
        val d = names.size + 1
        val rows = x.map { doubleArrayOf(1.0, *it) }
        val xtx = Array(d) { DoubleArray(d) }
        val xty = DoubleArray(d)
        for (i in 0 until n) for (a in 0 until d) {
            xty[a] += rows[i][a] * y[i]
            for (b in 0 until d) xtx[a][b] += rows[i][a] * rows[i][b]
        }
        val inv = inverse(xtx)
        val w = mulVec(inv, xty)
        var sse = 0.0
        val mean = y.average()
        var sst = 0.0
        for (i in 0 until n) {
            var fit = 0.0
            for (j in 0 until d) fit += rows[i][j] * w[j]
            sse += (y[i] - fit) * (y[i] - fit)
            sst += (y[i] - mean) * (y[i] - mean)
        }
        val df = n - d
        val sigma2 = if (df > 0) sse / df else Double.NaN
        val q = if (df > 0) tQuantile(0.975, df.toDouble()) else Double.NaN
        val terms = (0 until d).map { j ->
            val se = sqrt(max(sigma2 * inv[j][j], 0.0))
            val t = if (se > 0) w[j] / se else 0.0
            Term(if (j == 0) "Intercept" else names[j - 1], w[j], se, t,
                if (df > 0) 2 * tSf(abs(t), df.toDouble()) else Double.NaN, w[j] - q * se, w[j] + q * se)
        }
        val r2 = if (sst > 0) 1 - sse / sst else Double.NaN
        val k = d - 1
        val f = if (k > 0 && df > 0 && sse > 0) ((sst - sse) / k) / (sse / df) else Double.NaN
        return Fit(
            family = Family.OLS, terms = terms, n = n, dfResid = df,
            r2 = r2, adjR2 = if (df > 0) 1 - (1 - r2) * (n - 1) / df else Double.NaN,
            fStat = f, fP = if (!f.isNaN()) fSf(f, k.toDouble(), df.toDouble()) else Double.NaN,
            sigma = sqrt(sigma2),
        )
    }

    // ---------------------------------------------------------------- simple tests

    /** Wilson score 95% interval for k successes out of n. */
    fun wilson(k: Int, n: Int): Pair<Double, Double> {
        if (n == 0) return Double.NaN to Double.NaN
        val z = 1.959963984540054
        val p = k.toDouble() / n
        val den = 1 + z * z / n
        val centre = (p + z * z / (2 * n)) / den
        val half = z * sqrt(p * (1 - p) / n + z * z / (4.0 * n * n)) / den
        return max(0.0, centre - half) to min(1.0, centre + half)
    }

    data class Diff(val diff: Double, val low: Double, val high: Double, val p: Double)

    /** p1 - p2 with a 95% Wald CI and a pooled two-sided z-test. */
    fun twoProportions(k1: Int, n1: Int, k2: Int, n2: Int): Diff {
        if (n1 == 0 || n2 == 0) return Diff(Double.NaN, Double.NaN, Double.NaN, Double.NaN)
        val p1 = k1.toDouble() / n1
        val p2 = k2.toDouble() / n2
        val diff = p1 - p2
        val se = sqrt(p1 * (1 - p1) / n1 + p2 * (1 - p2) / n2)
        val pool = (k1 + k2).toDouble() / (n1 + n2)
        val se0 = sqrt(pool * (1 - pool) * (1.0 / n1 + 1.0 / n2))
        val p = if (se0 > 0) 2 * normalSf(abs(diff) / se0) else Double.NaN
        return Diff(diff, diff - 1.96 * se, diff + 1.96 * se, p)
    }

    /** Area under the ROC curve (Mann-Whitney U), ties counted as half. */
    fun auc(scores: DoubleArray, labels: List<Boolean>): Double {
        val n1 = labels.count { it }
        val n0 = labels.size - n1
        if (n1 == 0 || n0 == 0) return Double.NaN
        val order = scores.indices.sortedBy { scores[it] }
        val ranks = DoubleArray(scores.size)
        var i = 0
        while (i < order.size) {
            var j = i
            while (j + 1 < order.size && scores[order[j + 1]] == scores[order[i]]) j++
            val r = (i + j) / 2.0 + 1
            for (k in i..j) ranks[order[k]] = r
            i = j + 1
        }
        var sum = 0.0
        for (k in labels.indices) if (labels[k]) sum += ranks[k]
        return (sum - n1 * (n1 + 1) / 2.0) / (n1.toDouble() * n0)
    }

    // ---------------------------------------------------------------- control charts

    data class ControlChart(
        val values: DoubleArray,
        val center: DoubleArray,
        val ucl: DoubleArray,
        val lcl: DoubleArray,
        /** Beyond the 3-sigma limits (Western Electric rule 1). */
        val beyond: BooleanArray,
        /** Ends a run of 8 on the same side of the centre line (rule 4). */
        val run8: BooleanArray,
        val movingRanges: DoubleArray = DoubleArray(0),
        val mrUcl: Double = Double.NaN,
    ) {
        val signals: Int get() = values.indices.count { beyond[it] || run8[it] }
    }

    private fun runRule(v: DoubleArray, c: DoubleArray, length: Int = 8): BooleanArray {
        val out = BooleanArray(v.size)
        var run = 0
        var lastSide = 0
        for (i in v.indices) {
            val side = kotlin.math.sign(v[i] - c[i]).toInt()
            run = if (side != 0 && side == lastSide) run + 1 else if (side != 0) 1 else 0
            lastSide = side
            if (run >= length) out[i] = true
        }
        return out
    }

    /** p-chart: proportion defective with limits that vary with each day's sample size. */
    fun pChart(defects: IntArray, totals: IntArray): ControlChart {
        val pbar = defects.sum().toDouble() / max(totals.sum(), 1)
        val p = DoubleArray(defects.size) { if (totals[it] > 0) defects[it].toDouble() / totals[it] else 0.0 }
        val c = DoubleArray(p.size) { pbar }
        val ucl = DoubleArray(p.size) { min(1.0, pbar + 3 * sqrt(pbar * (1 - pbar) / max(totals[it], 1))) }
        val lcl = DoubleArray(p.size) { max(0.0, pbar - 3 * sqrt(pbar * (1 - pbar) / max(totals[it], 1))) }
        return ControlChart(p, c, ucl, lcl, BooleanArray(p.size) { p[it] > ucl[it] || p[it] < lcl[it] }, runRule(p, c))
    }

    /** c-chart: count per day with Poisson limits. */
    fun cChart(counts: IntArray): ControlChart {
        val v = DoubleArray(counts.size) { counts[it].toDouble() }
        val cbar = if (v.isEmpty()) 0.0 else v.average()
        val c = DoubleArray(v.size) { cbar }
        val ucl = DoubleArray(v.size) { cbar + 3 * sqrt(cbar) }
        val lcl = DoubleArray(v.size) { max(0.0, cbar - 3 * sqrt(cbar)) }
        return ControlChart(v, c, ucl, lcl, BooleanArray(v.size) { v[it] > ucl[it] || v[it] < lcl[it] }, runRule(v, c))
    }

    /** Individuals and moving range (XmR): limits = mean ± 2.66 × average moving range. */
    fun xmrChart(x: DoubleArray, floor: Double = 0.0): ControlChart {
        val mr = DoubleArray(max(x.size - 1, 0)) { abs(x[it + 1] - x[it]) }
        val mrbar = if (mr.isEmpty()) 0.0 else mr.average()
        val mean = if (x.isEmpty()) 0.0 else x.average()
        val c = DoubleArray(x.size) { mean }
        val ucl = DoubleArray(x.size) { mean + 2.66 * mrbar }
        val lcl = DoubleArray(x.size) { max(floor, mean - 2.66 * mrbar) }
        return ControlChart(x, c, ucl, lcl, BooleanArray(x.size) { x[it] > ucl[it] || x[it] < lcl[it] },
            runRule(x, c), mr, 3.267 * mrbar)
    }

    // ---------------------------------------------------------------- survival & misc

    data class Survival(val t: DoubleArray, val s: DoubleArray, val low: DoubleArray, val high: DoubleArray, val median: Double)

    /** Kaplan-Meier estimate with Greenwood 95% bands. */
    fun kaplanMeier(durations: DoubleArray, observed: BooleanArray): Survival {
        val order = durations.indices.sortedBy { durations[it] }
        val t = mutableListOf(0.0)
        val s = mutableListOf(1.0)
        val lo = mutableListOf(1.0)
        val hi = mutableListOf(1.0)
        var surv = 1.0
        var varSum = 0.0
        var atRisk = durations.size
        var i = 0
        while (i < order.size) {
            val tt = durations[order[i]]
            var j = i
            var deaths = 0
            while (j < order.size && durations[order[j]] == tt) {
                if (observed[order[j]]) deaths++
                j++
            }
            if (deaths > 0) {
                surv *= 1 - deaths.toDouble() / atRisk
                if (atRisk > deaths) varSum += deaths.toDouble() / (atRisk.toDouble() * (atRisk - deaths))
                val se = surv * sqrt(varSum)
                t += tt; s += surv; lo += max(0.0, surv - 1.96 * se); hi += min(1.0, surv + 1.96 * se)
            }
            atRisk -= j - i
            i = j
        }
        val median = t.indices.firstOrNull { s[it] <= 0.5 }?.let { t[it] } ?: Double.NaN
        return Survival(t.toDoubleArray(), s.toDoubleArray(), lo.toDoubleArray(), hi.toDoubleArray(), median)
    }

    fun median(v: DoubleArray): Double {
        if (v.isEmpty()) return Double.NaN
        val s = v.sorted()
        return if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2
    }

    fun longestRun(flags: List<Boolean>): Int {
        var best = 0
        var cur = 0
        for (f in flags) {
            cur = if (f) cur + 1 else 0
            best = max(best, cur)
        }
        return best
    }
}
