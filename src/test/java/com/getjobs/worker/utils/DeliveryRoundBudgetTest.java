package com.getjobs.worker.utils;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
class DeliveryRoundBudgetTest {
    @Test void expirationIsObservedOnlyAtTheNextBoundaryAndDoesNotLeakToAnotherTask(){
        try{DeliveryRoundBudget.beginMillis(0);assertFalse(DeliveryRoundBudget.yielded());assertTrue(DeliveryRoundBudget.reached());assertTrue(DeliveryRoundBudget.yielded());}
        finally{DeliveryRoundBudget.clear();}
        assertFalse(DeliveryRoundBudget.reached());assertFalse(DeliveryRoundBudget.yielded());
    }
}
