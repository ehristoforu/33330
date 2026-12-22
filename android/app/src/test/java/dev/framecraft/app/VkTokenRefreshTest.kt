package dev.framecraft.app

import dev.framecraft.app.carrier.VkTokenRefresh
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class VkTokenRefreshTest {
    @Test
    fun parsesNestedWebToken() {
        val body = """{"data":{"access_token":"vk1.a.abc"}}"""
        assertEquals("vk1.a.abc", VkTokenRefresh.parseWebToken(body))
    }

    @Test
    fun parsesFlatToken() {
        assertEquals("vk1.a.xyz", VkTokenRefresh.parseWebToken("""{"access_token":"vk1.a.xyz"}"""))
    }

    @Test
    fun rejectsMissingOrWhitespaceToken() {
        assertNull(VkTokenRefresh.parseWebToken("""{"error":{"error_msg":"denied"}}"""))
        assertNull(VkTokenRefresh.parseWebToken("""{"data":{"access_token":"bad token"}}"""))
        assertNull(VkTokenRefresh.parseWebToken(""))
    }
}
