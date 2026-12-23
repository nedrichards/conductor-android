// SPDX-License-Identifier: GPL-3.0-only WITH AdditionRef-Conductor-Cast-Exception
// See COPYING and licenses/AdditionRef-Conductor-Cast-Exception.txt.
package com.nedrichards.conductor.data

import com.nedrichards.conductor.domain.ConductorException
import com.nedrichards.conductor.domain.Issue
import okhttp3.Dns
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import java.net.InetAddress
import java.net.Proxy
import java.net.UnknownHostException
import java.util.concurrent.TimeUnit

internal fun endpoint(raw: String, allowHttp: Boolean): HttpUrl {
    val address = raw.trim()
    if (address.any { it.isWhitespace() || it == '\\' } ||
        !address.contains("://") || '@' in address.substringAfter("://").substringBefore('/')
    ) throw ConductorException(Issue.INVALID_ADDRESS)
    val url = address.toHttpUrlOrNull() ?: throw ConductorException(Issue.INVALID_ADDRESS)
    if (url.query != null || url.fragment != null || url.username.isNotEmpty() || url.password.isNotEmpty()) {
        throw ConductorException(Issue.INVALID_ADDRESS)
    }
    if (!url.isHttps && !allowHttp) throw ConductorException(Issue.HTTP_CONSENT_REQUIRED)
    if (!url.isHttps && (':' in url.host || url.host.all { it.isDigit() || it == '.' })) {
        if (!runCatching { privateAddress(InetAddress.getByName(url.host)) }.getOrDefault(false)) {
            throw ConductorException(Issue.INVALID_ADDRESS)
        }
    }
    return url.newBuilder().encodedPath(url.encodedPath.trimEnd('/').ifEmpty { "/" }).build()
}

internal fun privateAddress(address: InetAddress): Boolean {
    val bytes = address.address
    val first = bytes[0].toInt() and 0xff
    val second = bytes[1].toInt() and 0xff
    if (address.isAnyLocalAddress || address.isLoopbackAddress || address.isMulticastAddress) return false
    return if (bytes.size == 4) {
        first == 10 ||
            (first == 172 && second in 16..31) ||
            (first == 192 && second == 168) ||
            // CGNAT / Tailscale (100.64.0.0/10): reachable from the phone on VPN, though
            // Cast speakers typically cannot route it and ISP carrier NAT is not a home LAN.
            (first == 100 && second in 64..127) ||
            address.isLinkLocalAddress
    } else {
        // Use site-routable ULA. IPv6 link-local literals require a scope ID and
        // a receiver cannot reuse a zone on the phone.
        first in 0xfc..0xfd
    }
}

internal fun privateDns(delegate: Dns = Dns.SYSTEM): Dns = Dns { host ->
    delegate.lookup(host).also { addresses ->
        if (addresses.isEmpty() || addresses.any { !privateAddress(it) }) {
            throw UnknownHostException("Cleartext endpoint must resolve to private addresses")
        }
    }
}

internal fun safeHttpClient(): OkHttpClient = OkHttpClient.Builder()
    .followRedirects(false)
    .followSslRedirects(false)
    .retryOnConnectionFailure(false)
    .proxy(Proxy.NO_PROXY)
    .connectTimeout(6, TimeUnit.SECONDS)
    .readTimeout(30, TimeUnit.SECONDS)
    .build()

internal fun HttpUrl.contains(url: HttpUrl): Boolean =
    scheme == url.scheme && host == url.host && port == url.port &&
        url.encodedPath.startsWith(encodedPath.trimEnd('/') + "/")

internal fun HttpUrl.apiPath(vararg segments: String): HttpUrl.Builder = newBuilder()
    .encodedPath(encodedPath.trimEnd('/').ifEmpty { "/" })
    .apply { segments.forEach(::addPathSegment) }
