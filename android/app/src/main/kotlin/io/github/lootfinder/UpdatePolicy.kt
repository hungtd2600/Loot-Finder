package io.github.lootfinder

internal data class UpdateRelease(val versionCode:Long,val version:String,val url:String,val bytes:Long,val sha256:String,val minSdk:Int,val abi:String,val packageName:String) {
    fun validate(installed:Long,sdk:Int,abis:List<String>) {
        require(versionCode>installed){"Phiên bản đang dùng đã mới nhất"}
        require(version.isNotBlank()&&version.length<=80)
        require(packageName=="io.github.lootfinder"){"Sai ứng dụng"}
        require(minSdk<=sdk&&minSdk>=28&&abi in abis){"Bản mới không hỗ trợ thiết bị này"}
        require(bytes in 1_000_000L..100_000_000L){"Kích thước APK không hợp lệ"}
        require(sha256.matches(Regex("[a-f0-9]{64}"))){"Checksum không hợp lệ"}
        require(url.matches(Regex("https://github\\.com/hungtd2600/Loot-Finder/releases/download/[A-Za-z0-9._-]+/Loot-Finder-[A-Za-z0-9._-]+\\.apk"))){"Địa chỉ APK không thuộc bản phát hành Loot Finder"}
    }
}

internal object UpdatePolicy {
    fun shouldResume(wasRunning:Boolean,sameFence:Boolean,desiredRunning:Boolean,installed:Long,target:Long)=wasRunning&&sameFence&&desiredRunning&&installed==target
    fun validRedirect(host:String,https:Boolean)=https&&host in setOf("github.com","release-assets.githubusercontent.com","objects.githubusercontent.com")
}
