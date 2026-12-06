package io.github.lootfinder
import org.junit.Assert.*
import org.junit.Test
class UpdatePolicyTest {
    private val release=UpdateRelease(13,"0.5.4","https://github.com/hungtd2600/Loot-Finder/releases/download/v0.5.4/Loot-Finder-0.5.4.apk",23_000_000,"a".repeat(64),30,"arm64-v8a","io.github.lootfinder")
    private fun rejected(value:UpdateRelease,installed:Long=12){assertThrows(IllegalArgumentException::class.java){value.validate(installed,33,listOf("arm64-v8a"))}}
    @Test fun onlyNewCompatibleOfficialReleaseIsAccepted() {
        release.validate(12,33,listOf("arm64-v8a"));rejected(release,13);rejected(release.copy(packageName="other.app"));rejected(release.copy(bytes=200_000_000));rejected(release.copy(sha256="bad"));rejected(release.copy(abi="x86"));rejected(release.copy(minSdk=40));rejected(release.copy(url="https://other.example/app.apk"))
    }
    @Test fun redirectsNeverDowngradeTlsOrDiscloseCredentialsToOtherHosts() {
        assertTrue(UpdatePolicy.validRedirect("release-assets.githubusercontent.com",true));assertFalse(UpdatePolicy.validRedirect("github.com.evil.example",true));assertFalse(UpdatePolicy.validRedirect("github.com",false))
    }
    @Test fun replacedPackageAloneDoesNotAuthorizeAutomaticFarming() {
        assertTrue(UpdatePolicy.shouldResume(true,true,true,13,13))
        assertFalse(UpdatePolicy.shouldResume(true,false,true,13,13));assertFalse(UpdatePolicy.shouldResume(true,true,false,13,13));assertFalse(UpdatePolicy.shouldResume(false,true,true,13,13));assertFalse(UpdatePolicy.shouldResume(true,true,true,12,13))
    }
}
