package app.pottytrainer.report

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Reference values from scipy 1.18 / statsmodels. */
class StatsTest {
    @Test
    fun distributionFunctions() {
        assertEquals(0.024997895148220435, Stats.normalSf(1.96), 1e-12)
        assertEquals(1.959963984540054, Stats.normalQuantile(0.975), 1e-9)
        assertEquals(0.036935598106461326, Stats.tSf(2.1, 7.0), 1e-10)
        assertEquals(2.1788128296672284, Stats.tQuantile(0.975, 12.0), 1e-8)
        assertEquals(0.15110239109845824, Stats.chi2Sf(5.3, 3.0), 1e-10)
        assertEquals(0.062267393688584964, Stats.fSf(3.2, 2.0, 20.0), 1e-10)
    }

    @Test
    fun logisticMatchesStatsmodels() {
        val x1 = doubleArrayOf(0.0, 0.0, 0.0, 0.0, 1.0, 1.0, 1.0, 1.0, 0.0, 1.0, 0.0, 1.0, 1.0, 0.0, 0.0, 1.0, 1.0, 1.0, 0.0, 0.0)
        val x2 = doubleArrayOf(1.2, 0.4, 2.2, 1.9, 0.3, 0.8, 1.5, 2.5, 0.1, 0.7, 1.1, 1.8, 0.2, 2.9, 0.6, 1.3, 2.0, 0.5, 1.7, 2.4)
        val y = doubleArrayOf(0.0, 0.0, 1.0, 1.0, 0.0, 0.0, 1.0, 1.0, 0.0, 0.0, 1.0, 1.0, 0.0, 1.0, 0.0, 1.0, 1.0, 0.0, 0.0, 1.0)
        val fit = Stats.glm(listOf("x1", "x2"), x1.indices.map { doubleArrayOf(x1[it], x2[it]) }, y,
            Stats.Family.LOGISTIC, ridge = 0.0)
        val ref = listOf(-6.940564224741779 to 3.2562100223089043, 1.7835079620669716 to 1.9217020620063168,
            4.744045169274954 to 2.046451963799776)
        fit.terms.zip(ref).forEach { (t, r) ->
            assertEquals(r.first, t.coef, 1e-5)
            assertEquals(r.second, t.se, 1e-4)
        }
        assertEquals(0.03304917137890906, fit.terms[0].p, 1e-5)
        assertEquals(-4.694631790464288, fit.logLik, 1e-6)
        assertEquals(-13.862943611198906, fit.logLikNull, 1e-6)
        assertEquals(0.00010429242551080248, fit.lrP, 1e-8)
        assertTrue(fit.auc > 0.9)
    }

    @Test
    fun poissonWithOffsetMatchesStatsmodels() {
        val cnt = doubleArrayOf(0.0, 1.0, 2.0, 0.0, 3.0, 1.0, 0.0, 2.0, 4.0, 1.0, 0.0, 1.0)
        val wk = doubleArrayOf(0.0, 0.14, 0.28, 0.43, 0.57, 0.71, 0.86, 1.0, 1.14, 1.29, 1.43, 1.57)
        val tot = doubleArrayOf(5.0, 6.0, 7.0, 5.0, 8.0, 6.0, 4.0, 7.0, 9.0, 6.0, 5.0, 6.0)
        val fit = Stats.glm(listOf("week"), wk.map { doubleArrayOf(it) }, cnt, Stats.Family.POISSON,
            offset = DoubleArray(tot.size) { kotlin.math.ln(tot[it]) }, ridge = 0.0)
        assertEquals(-1.7427631219051256, fit.terms[0].coef, 1e-6)
        assertEquals(0.1800180939736185, fit.terms[1].coef, 1e-6)
        assertEquals(0.5377483586984655, fit.terms[1].se, 1e-6)
        assertEquals(-15.262226183326822, fit.logLik, 1e-6)
    }

    @Test
    fun olsMatchesStatsmodels() {
        val y = doubleArrayOf(3.1, 4.0, 5.2, 5.9, 7.1, 8.2, 8.8, 10.1, 11.2, 11.8)
        val fit = Stats.ols(listOf("x", "w"), (1..10).map { doubleArrayOf(it.toDouble(), ((it + 1) % 2).toDouble()) }, y)
        assertEquals(0.9900000000000012, fit.terms[1].coef, 1e-9)
        assertEquals(0.018898223650461322, fit.terms[1].se, 1e-9)
        assertEquals(0.5396099432302383, fit.terms[2].p, 1e-8)
        assertEquals(0.9975224220801744, fit.r2, 1e-10)
        assertEquals(1409.17, fit.fStat, 1e-6)
    }

    @Test
    fun intervalsAndTests() {
        val (lo, hi) = Stats.wilson(8, 10)
        assertEquals(0.4901624, lo, 1e-6)
        assertEquals(0.9433178, hi, 1e-6)
        val d = Stats.twoProportions(40, 50, 30, 50)
        assertEquals(0.2, d.diff, 1e-12)
        assertTrue(d.p in 0.02..0.04)
        assertEquals(0.75, Stats.auc(doubleArrayOf(0.1, 0.4, 0.35, 0.8), listOf(false, false, true, true)), 1e-12)
    }

    @Test
    fun controlCharts() {
        val c = Stats.cChart(intArrayOf(1, 0, 2, 1, 9, 1, 0))
        val cbar = 14.0 / 7
        assertEquals(cbar + 3 * kotlin.math.sqrt(cbar), c.ucl[0], 1e-12)
        assertTrue(c.beyond[4])
        assertFalse(c.beyond[0])
        val p = Stats.pChart(intArrayOf(1, 1, 5), intArrayOf(10, 10, 10))
        assertEquals(7.0 / 30, p.center[0], 1e-12)
        val x = Stats.xmrChart(doubleArrayOf(10.0, 12.0, 11.0, 13.0, 30.0))
        assertEquals((2 + 1 + 2 + 17) / 4.0, x.movingRanges.average(), 1e-12)
        val run = Stats.xmrChart(DoubleArray(12) { if (it < 9) 1.0 else 10.0 })
        assertTrue(run.run8[8])
    }

    @Test
    fun kaplanMeier() {
        val km = Stats.kaplanMeier(doubleArrayOf(1.0, 2.0, 3.0, 4.0), booleanArrayOf(true, true, false, true))
        // S(1)=3/4, S(2)=1/2, censored at 3, S(4)=0.
        assertEquals(listOf(0.0, 1.0, 2.0, 4.0), km.t.toList())
        assertEquals(0.5, km.s[2], 1e-12)
        assertEquals(0.0, km.s[3], 1e-12)
        assertEquals(2.0, km.median, 1e-12)
    }
}
