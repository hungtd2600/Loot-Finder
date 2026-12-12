package io.github.lootfinder
/** Classifies observed symptoms only, never claims to have counted deployed units. */
internal object DiagnosticRules {
 fun code(reason:String,phase:String):String=when {
  reason.startsWith("CHEST")->"CHEST_BLOCKED"
  reason.startsWith("REWARD")->"REWARD_BLOCKED"
  phase=="MANUAL"||reason.contains("Người dùng")->"USER_REPORTED"
  reason.contains("đọc")&&reason.contains("tài nguyên")->"OCR_UNREADABLE"
  reason.contains("bị ngắt")->"GESTURE_INTERRUPTED"
  reason.contains("callback")->"CALLBACK_TIMEOUT"
  reason.contains("chụp")->"CAPTURE_FAILED"
  reason.contains("phục hồi")->"RECOVERY"
  else->"STATE_OR_PROCESS_FAILURE"
 }
}
