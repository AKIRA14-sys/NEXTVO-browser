package com.nextvo.browser

import com.nextvo.browser.commercial.*
import org.junit.Assert.*
import org.junit.Test
class LandedCostTest {
 @Test fun missingCostDoesNotBecomeZero(){val r=LandedCost.calculate(CostInput(10.0,null,5.0,2.0,currency="USD"));assertNull(r.total);assertTrue("Supplier delivery" in r.missing)}
 @Test fun computesCompleteEstimatedCost(){val r=LandedCost.calculate(CostInput(10.0,2.0,3.0,1.0,additional=2.0,units=2,currency="USD",rateToDisplayCurrency=1500.0));assertEquals(27000.0,r.total!!,0.01);assertEquals(13500.0,r.perUnit!!,0.01);assertTrue(r.isEstimate)}
}
