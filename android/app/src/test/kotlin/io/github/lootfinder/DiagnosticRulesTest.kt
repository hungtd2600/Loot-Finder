package io.github.lootfinder
import org.junit.Assert.*
import org.junit.Test
class DiagnosticRulesTest {
 @Test fun manualIsNotAnObservedDeploymentFailure(){assertEquals("USER_REPORTED",DiagnosticRules.code("quân còn trong ô","MANUAL"))}
 @Test fun unreadableResourcesHaveExplicitSymptom(){assertEquals("OCR_UNREADABLE",DiagnosticRules.code("Không đọc chắc đầy đủ tài nguyên","LOOT"))}
 @Test fun interruptionAndMissingCallbackAreDistinct(){assertEquals("GESTURE_INTERRUPTED",DiagnosticRules.code("Cử chỉ bị ngắt","DEPLOY"));assertEquals("CALLBACK_TIMEOUT",DiagnosticRules.code("Hết giờ callback","DEPLOY"))}
}
