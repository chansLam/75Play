package com.shilapi.xcertplay.transport

import java.security.cert.CertificateException
import java.security.cert.CertificateFactory
import java.security.cert.X509Certificate
import org.conscrypt.Conscrypt
import org.junit.Assert.assertThrows
import org.junit.Test

class LockdownPeerTrustTest {
    @Test fun onlyPairedDeviceMayActAsServer() {
        val record = LockdownPairRecordGenerator.generate(PUBLIC_KEY.toByteArray(), "wifi", "host", "system")
        val factory = CertificateFactory.getInstance("X.509", Conscrypt.newProvider())
        fun certificate(bytes: ByteArray) = factory.generateCertificate(bytes.inputStream()) as X509Certificate
        val device = certificate(record.deviceCertificatePem)
        val host = certificate(record.hostCertificatePem)
        val trust = LockdownPeerTrust(record)
        trust.checkServerTrusted(arrayOf(device), "RSA")
        assertThrows(CertificateException::class.java) { trust.checkServerTrusted(arrayOf(host, device), "RSA") }
        assertThrows(CertificateException::class.java) { trust.checkServerTrusted(emptyArray(), "RSA") }
        assertThrows(CertificateException::class.java) { trust.checkClientTrusted(arrayOf(device), "RSA") }
    }

    companion object {
        private const val PUBLIC_KEY = """-----BEGIN RSA PUBLIC KEY-----
MIIBCgKCAQEAk2WyjexRR9KvRRfD4wSoNy1eUXBSg1dz+ze3vTQJpmJ9TtAvE6Ez
NgIqHfRARun+KkMNYERCo1BUGTP52S4vKeHCOV+BnzRLSo+a/DluzfWHIhPRY2sM
R+lgn7AGM4oJXjKPYoFhcD6ef8m/u+wky5fGBXpA3liv3pspu5TKR5tzdXAqKkrz
788GZ6OpvD5lVr1T4nLd+A95uXCyRrv/sE7htVroAodRLKUQ5WRm1bNuWAqVWEFs
mXySUv3vKHz6QVAGF7e8cPfSOMgC+xCTLjmYKVgHvRfVQ9PcZSx8NOiP2JUCgvUe
l/A1WqU9RfCmg9ukOJcNGO6xh1wGlI1REQIDAQAB
-----END RSA PUBLIC KEY-----
"""
    }
}
