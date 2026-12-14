package com.bkktv.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ClearKeyTest {
    @Test fun base64url_rfc4648_vectors() {
        assertEquals("", base64Url(byteArrayOf()))
        assertEquals("Zg", base64Url("f".toByteArray()))
        assertEquals("Zm8", base64Url("fo".toByteArray()))
        assertEquals("Zm9v", base64Url("foo".toByteArray()))
        assertEquals("-_8", base64Url(byteArrayOf(0xfb.toByte(), 0xff.toByte()))) // url-safe alphabet, no padding
    }

    @Test fun single_key_json() {
        // expected values cross-checked with python base64.urlsafe_b64encode
        val json = clearKeyJson("000102030405060708090a0b0c0d0e0f:fffefdfcfbfaf9f8f7f6f5f4f3f2f1f0")
        assertEquals("""{"keys":[{"kty":"oct","k":"__79_Pv6-fj39vX08_Lx8A","kid":"AAECAwQFBgcICQoLDA0ODw"}],"type":"temporary"}""", json)
    }

    @Test fun multiple_keys() {
        val json = clearKeyJson("00000000000000000000000000000001:11111111111111111111111111111111, 00000000000000000000000000000002:22222222222222222222222222222222")!!
        assertEquals(2, Regex("\"kty\":\"oct\"").findAll(json).count())
        assertTrue(json.contains("\"kid\":\"AAAAAAAAAAAAAAAAAAAAAQ\"") && json.contains("\"kid\":\"AAAAAAAAAAAAAAAAAAAAAg\""))
    }

    @Test fun malformed_or_url_returns_null() {
        assertNull(clearKeyJson("zz:11"))
        assertNull(clearKeyJson("0011"))
        assertNull(clearKeyJson("https://lic.example/key"))
    }

    @Test fun inline_json_passthrough() = assertEquals("""{"keys":[]}""", clearKeyJson("""{"keys":[]}"""))

    @Test fun url_detection() { assertTrue(isUrl(" https://a/b")); assertTrue(!isUrl("00:11")) }

    @Test fun empty_pair_and_wrong_length_return_null() { // L8
        assertNull(clearKeyJson(":"))
        assertNull(clearKeyJson("0011:2233"))
    }
}
