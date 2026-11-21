package com.farolink.desktop

import com.farolink.protocol.TlsIdentity
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder
import java.math.BigInteger
import java.security.KeyPairGenerator
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.util.Date

internal object IdentityCertificates {
    fun create(): DesktopIdentity {
        val pair = KeyPairGenerator.getInstance("EC").apply { initialize(ECGenParameterSpec("secp256r1")) }.generateKeyPair()
        val name = X500Name("CN=FaroLink")
        val certificate = JcaX509CertificateConverter().getCertificate(
            JcaX509v3CertificateBuilder(name, BigInteger(160, SecureRandom()).abs().add(BigInteger.ONE),
                Date(System.currentTimeMillis() - 86_400_000), Date(System.currentTimeMillis() + 10L * 365 * 86_400_000), name, pair.public)
                .build(JcaContentSignerBuilder("SHA256withECDSA").build(pair.private)))
        return DesktopIdentity(TlsIdentity(certificate, pair.private), pair.private.encoded)
    }
}
