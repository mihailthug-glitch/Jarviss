package com.kumar.jarvis
import org.junit.Assert.*
import org.junit.Test
class AgentVisionBudgetTest {
    @Test fun neverWithoutConsentOrScreen() {
        val b=AgentVisionBudget()
        assertFalse(b.shouldCapture(false,"App",true,true))
        assertFalse(b.shouldCapture(true,"",true,true))
    }
    @Test fun atMostThreeDifferentScreens() {
        val b=AgentVisionBudget()
        assertTrue(b.shouldCapture(true,"A",false,false))
        assertFalse(b.shouldCapture(true,"A",true,true))
        assertTrue(b.shouldCapture(true,"B",true,false))
        assertTrue(b.shouldCapture(true,"C",true,false))
        assertFalse(b.shouldCapture(true,"D",true,true))
    }
    @Test fun denseSemanticScreenDoesNotNeedExtraFrames() {
        val b=AgentVisionBudget()
        assertFalse(b.shouldCapture(true,"@ui:0000000000000001 @ui:0000000000000002 @ui:0000000000000003",false,false))
        assertTrue(b.shouldCapture(true,"first",false,false))
        b.disableForTask()
        assertFalse(b.shouldCapture(true,"new screen",true,true))
    }
}
