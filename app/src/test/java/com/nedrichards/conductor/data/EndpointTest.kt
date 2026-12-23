// SPDX-License-Identifier: GPL-3.0-only WITH AdditionRef-Conductor-Cast-Exception
// See COPYING and licenses/AdditionRef-Conductor-Cast-Exception.txt.
package com.nedrichards.conductor.data

import com.nedrichards.conductor.domain.ConductorException
import com.nedrichards.conductor.domain.Issue
import okhttp3.Dns
import org.junit.Assert.*
import org.junit.Test
import java.net.InetAddress
import java.net.UnknownHostException

class EndpointTest {
    @Test fun retainsPortAndReverseProxyPath() {
        val address = endpoint(" HTTPS://Music.Example.Test:8443/jellyfin/ ", false)
        assertEquals("https://music.example.test:8443/jellyfin", address.toString())
        assertEquals("https://music.example.test:8443/jellyfin/Items/a%2Fb",
            address.apiPath("Items", "a/b").build().toString())
        assertFalse(address.contains(endpoint("https://music.example.test:8443/jellyfins/Items", false)))
        assertFalse(address.contains(endpoint("https://music.example.test:443/jellyfin/Items", false)))
    }

    @Test fun rejectsCredentialsAndAmbiguousAddresses() {
        for (input in listOf("ftp://music.example.test", "https://person:secret@music.example.test",
            "https://@music.example.test", "https://music.example.test?q=secret",
            "https://music.example.test/#secret", "https://music.example.test\\x")) {
            val failure = assertThrows(ConductorException::class.java) { endpoint(input, true) }
            assertEquals(Issue.INVALID_ADDRESS, failure.issue)
            assertNull(failure.cause)
            assertFalse(failure.toString().contains("secret"))
        }
    }

    @Test fun requiresExplicitAndPrivateCleartext() {
        val address = "http://192.0.2.18:8096/media"
        assertEquals(Issue.HTTP_CONSENT_REQUIRED,
            assertThrows(ConductorException::class.java) { endpoint(address, false) }.issue)
        assertEquals(Issue.INVALID_ADDRESS,
            assertThrows(ConductorException::class.java) { endpoint(address, true) }.issue)
        for (host in listOf("10.0.0.4", "172.16.0.4", "192.168.10.2", "100.64.0.4", "[fd00::4]")) {
            assertEquals("http://$host:8096/media", endpoint("http://$host:8096/media", true).toString())
        }
        for (host in listOf("127.0.0.1", "0.0.0.0", "[::1]", "[2001:db8::4]")) {
            assertEquals(Issue.INVALID_ADDRESS,
                assertThrows(ConductorException::class.java) { endpoint("http://$host", true) }.issue)
        }
    }

    @Test fun rejectsDnsResponsesWithAnyNonprivateAddress() {
        val private = InetAddress.getByAddress(byteArrayOf(10, 1, 2, 3))
        val external = InetAddress.getByAddress(byteArrayOf(192.toByte(), 0, 2, 2))
        assertEquals(listOf(private), privateDns(Dns { listOf(private) }).lookup("media.example.test"))
        assertThrows(UnknownHostException::class.java) {
            privateDns(Dns { listOf(private, external) }).lookup("media.example.test")
        }
    }
}
