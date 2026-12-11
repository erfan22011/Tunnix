package com.tunnix.parser

import com.tunnix.core.models.NetworkType
import com.tunnix.core.models.ProtocolType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.charset.StandardCharsets
import java.util.Base64

class XrayJsonSubscriptionParserTest {

    @Test
    fun `test parsing 3x-ui JSON subscription array with multiple protocols`() {
        val json = """
            [
              {
                "remarks": "DE-XHTTP-2053",
                "outbounds": [
                  {
                    "tag": "proxy",
                    "protocol": "vless",
                    "settings": {
                      "vnext": [
                        {
                          "address": "cdn.example.com",
                          "port": 2053,
                          "users": [
                            { "id": "00000000-0000-4000-8000-000000000001", "encryption": "none" }
                          ]
                        }
                      ]
                    },
                    "streamSettings": {
                      "network": "xhttp",
                      "security": "tls",
                      "tlsSettings": {
                        "serverName": "sni.example.com",
                        "alpn": ["h2", "http/1.1"],
                        "fingerprint": "chrome"
                      },
                      "xhttpSettings": {
                        "host": "host.example.com",
                        "path": "/xhttp",
                        "mode": "stream-up",
                        "extra": {
                          "xPaddingBytes": "100-1000"
                        }
                      }
                    }
                  },
                  { "tag": "direct", "protocol": "freedom", "settings": {} },
                  { "tag": "block", "protocol": "blackhole", "settings": {} }
                ]
              },
              {
                "remarks": "FI-REALITY",
                "outbounds": [
                  {
                    "tag": "proxy",
                    "protocol": "vless",
                    "settings": {
                      "vnext": [
                        {
                          "address": "reality.example.com",
                          "port": 443,
                          "users": [
                            { "id": "00000000-0000-4000-8000-000000000002", "flow": "xtls-rprx-vision" }
                          ]
                        }
                      ]
                    },
                    "streamSettings": {
                      "network": "tcp",
                      "security": "reality",
                      "realitySettings": {
                        "serverName": "www.microsoft.com",
                        "fingerprint": "chrome",
                        "publicKey": "testPubKey123",
                        "shortId": "abcd",
                        "spiderX": "/"
                      }
                    }
                  }
                ]
              },
              {
                "remarks": "VMESS-WS",
                "outbounds": [
                  {
                    "tag": "proxy",
                    "protocol": "vmess",
                    "settings": {
                      "vnext": [
                        {
                          "address": "ws.example.com",
                          "port": 80,
                          "users": [
                            { "id": "00000000-0000-4000-8000-000000000003", "alterId": 0, "security": "auto" }
                          ]
                        }
                      ]
                    },
                    "streamSettings": {
                      "network": "ws",
                      "security": "none",
                      "wsSettings": {
                        "path": "/ws",
                        "headers": { "Host": "ws-host.example.com" }
                      }
                    }
                  }
                ]
              },
              {
                "remarks": "TROJAN-GRPC",
                "outbounds": [
                  {
                    "tag": "proxy",
                    "protocol": "trojan",
                    "settings": {
                      "servers": [
                        { "address": "tj.example.com", "port": 443, "password": "secret-password" }
                      ]
                    },
                    "streamSettings": {
                      "network": "grpc",
                      "security": "tls",
                      "tlsSettings": { "serverName": "tj.example.com" },
                      "grpcSettings": { "serviceName": "grpc-svc", "multiMode": true }
                    }
                  }
                ]
              },
              {
                "remarks": "SS-TCP",
                "outbounds": [
                  {
                    "tag": "proxy",
                    "protocol": "shadowsocks",
                    "settings": {
                      "servers": [
                        {
                          "address": "ss.example.com",
                          "port": 8388,
                          "method": "2022-blake3-aes-128-gcm",
                          "password": "ss-password"
                        }
                      ]
                    },
                    "streamSettings": { "network": "tcp", "security": "none" }
                  }
                ]
              }
            ]
        """.trimIndent()

        val servers = SubscriptionParser.parse(json)
        assertEquals(5, servers.size)

        val xhttp = servers[0]
        assertEquals("DE-XHTTP-2053", xhttp.name)
        assertEquals(ProtocolType.VLESS, xhttp.protocol)
        assertEquals(NetworkType.XHTTP, xhttp.network)
        assertEquals(2053, xhttp.port)
        assertEquals("sni.example.com", xhttp.sni)
        assertEquals("h2,http/1.1", xhttp.alpn)
        assertEquals("stream-up", xhttp.mode)
        assertEquals("100-1000", xhttp.xPaddingBytes)

        val reality = servers[1]
        assertEquals(ProtocolType.VLESS, reality.protocol)
        assertEquals("reality", reality.security)
        assertEquals("xtls-rprx-vision", reality.flow)
        assertEquals("testPubKey123", reality.queryParams["pbk"])
        assertEquals("abcd", reality.queryParams["sid"])

        val vmess = servers[2]
        assertEquals(ProtocolType.VMESS, vmess.protocol)
        assertEquals(NetworkType.WS, vmess.network)
        assertEquals("/ws", vmess.path)
        assertEquals("ws-host.example.com", vmess.host)

        val trojan = servers[3]
        assertEquals(ProtocolType.TROJAN, trojan.protocol)
        assertEquals(NetworkType.GRPC, trojan.network)
        assertEquals("grpc-svc", trojan.queryParams["serviceName"])
        assertEquals("multi", trojan.queryParams["mode"])

        val ss = servers[4]
        assertEquals(ProtocolType.SHADOWSOCKS, ss.protocol)
        assertEquals("2022-blake3-aes-128-gcm", ss.encryption)
        assertEquals("ss-password", ss.uuid)
    }

    @Test
    fun `test parsing base64 encoded 3x-ui JSON subscription`() {
        val json = """
            {
              "remarks": "B64-JSON-Server",
              "outbounds": [
                {
                  "tag": "proxy",
                  "protocol": "vless",
                  "settings": {
                    "vnext": [
                      {
                        "address": "b64.example.com",
                        "port": 443,
                        "users": [
                          { "id": "00000000-0000-4000-8000-000000000009", "encryption": "none" }
                        ]
                      }
                    ]
                  },
                  "streamSettings": { "network": "tcp", "security": "tls" }
                }
              ]
            }
        """.trimIndent()

        val encoded = Base64.getEncoder().encodeToString(json.toByteArray(StandardCharsets.UTF_8))
        val servers = SubscriptionParser.parse(encoded)
        assertEquals(1, servers.size)
        assertEquals("B64-JSON-Server", servers[0].name)
        assertEquals("b64.example.com", servers[0].address)
    }

    @Test
    fun `test invalid or non-proxy JSON entries are ignored safely`() {
        val json = """
            [
              { "remarks": "InvalidPort", "outbounds": [{ "protocol": "vless", "settings": { "vnext": [{ "address": "a.com", "port": 99999, "users": [{ "id": "u1" }] }] } }] },
              { "remarks": "OnlyFreedom", "outbounds": [{ "tag": "direct", "protocol": "freedom", "settings": {} }] },
              { "remarks": "ValidOne", "outbounds": [{ "protocol": "trojan", "settings": { "servers": [{ "address": "ok.example.com", "port": 443, "password": "pw" }] } }] }
            ]
        """.trimIndent()

        val servers = XrayJsonSubscriptionParser.parse(json)
        assertEquals(1, servers.size)
        assertEquals("ValidOne", servers[0].name)
        assertTrue(XrayJsonSubscriptionParser.parse("{ malformed json").isEmpty())
    }
}
