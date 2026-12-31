package lofit

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.math.BigInteger
import java.net.InetAddress
import java.net.Socket
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.PrivateKey
import java.security.SecureRandom
import java.security.cert.X509Certificate
import java.security.spec.ECGenParameterSpec
import java.time.Instant
import java.time.temporal.ChronoUnit.DAYS
import java.util.Base64
import java.util.Date
import javax.net.ssl.KeyManagerFactory
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLSocket
import javax.net.ssl.SSLSocketFactory
import org.bouncycastle.asn1.x500.X500Name
import org.bouncycastle.asn1.x509.BasicConstraints
import org.bouncycastle.asn1.x509.ExtendedKeyUsage
import org.bouncycastle.asn1.x509.Extension
import org.bouncycastle.asn1.x509.GeneralName
import org.bouncycastle.asn1.x509.GeneralNames
import org.bouncycastle.asn1.x509.GeneralSubtree
import org.bouncycastle.asn1.x509.KeyPurposeId
import org.bouncycastle.asn1.x509.KeyUsage
import org.bouncycastle.asn1.x509.NameConstraints
import org.bouncycastle.cert.X509v3CertificateBuilder
import org.bouncycastle.cert.jcajce.JcaX509CertificateConverter
import org.bouncycastle.cert.jcajce.JcaX509v3CertificateBuilder
import org.bouncycastle.operator.jcajce.JcaContentSignerBuilder

/** Only the CA persists. Issue short-lived server certificates for current local addresses. */
internal class McpTls
private constructor(
    private val ca: X509Certificate,
    private val signingKey: PrivateKey,
) {
    companion object {
        private const val ALIAS = "lofit-mcp-ca"
        private val issuer = X500Name("CN=Lofit MCP CA")
        private val curve = ECGenParameterSpec("secp256r1")

        @Synchronized
        fun load(regenerate: Boolean = false): McpTls {
            val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
            val saved = store.getCertificate(ALIAS) as? X509Certificate
            if (!regenerate && saved != null && saved.basicConstraints == 0) {
                saved.checkValidity()
                return McpTls(saved, store.getKey(ALIAS, null) as PrivateKey)
            }
            val pair =
                KeyPairGenerator.getInstance("EC", "AndroidKeyStore")
                    .apply {
                        initialize(
                            KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_SIGN)
                                .setAlgorithmParameterSpec(curve)
                                .setDigests(KeyProperties.DIGEST_SHA256)
                                .build()
                        )
                    }
                    .generateKeyPair()
            val permitted =
                (listOf(
                        "127.0.0.0/8",
                        "::1/128",
                        "10.0.0.0/8",
                        "172.16.0.0/12",
                        "192.168.0.0/16",
                    ) + McpNetwork.vpnRanges)
                    .map { GeneralSubtree(GeneralName(GeneralName.iPAddress, it)) } +
                    GeneralSubtree(GeneralName(GeneralName.dNSName, "localhost"))
            val ca =
                certificate(pair, issuer, Instant.now().plus(3650, DAYS))
                    .addExtension(Extension.basicConstraints, true, BasicConstraints(0))
                    .addExtension(Extension.keyUsage, true, KeyUsage(KeyUsage.keyCertSign))
                    .addExtension(
                        Extension.nameConstraints,
                        true,
                        NameConstraints(permitted.toTypedArray(), null),
                    )
                    .signedBy(pair.private)
            store.setKeyEntry(ALIAS, pair.private, null, arrayOf(ca))
            return McpTls(ca, pair.private)
        }

        private fun certificate(pair: KeyPair, subject: X500Name, until: Instant) =
            JcaX509v3CertificateBuilder(
                issuer,
                BigInteger(159, SecureRandom()),
                Date.from(Instant.now().minus(1, DAYS)),
                Date.from(until),
                subject,
                pair.public,
            )

        private fun X509v3CertificateBuilder.signedBy(key: PrivateKey) =
            JcaX509CertificateConverter()
                .getCertificate(build(JcaContentSignerBuilder("SHA256withECDSA").build(key)))
    }

    fun pem(): String {
        val content = Base64.getEncoder().encodeToString(ca.encoded).chunked(64).joinToString("\n")
        return "-----BEGIN CERTIFICATE-----\n$content\n-----END CERTIFICATE-----\n"
    }

    private data class Server(val sockets: SSLSocketFactory, val renewAt: Instant)

    private val servers = android.util.LruCache<InetAddress, Server>(8)

    @Synchronized
    private fun factory(local: InetAddress): SSLSocketFactory {
        val now = Instant.now()
        servers.get(local)?.let { if (now < it.renewAt) return it.sockets }
        ca.checkValidity()
        val pair = KeyPairGenerator.getInstance("EC").apply { initialize(curve) }.generateKeyPair()
        val names = buildList {
            add(GeneralName(GeneralName.iPAddress, local.hostAddress!!.substringBefore('%')))
            if (local.isLoopbackAddress) add(GeneralName(GeneralName.dNSName, "localhost"))
        }
        val leaf =
            certificate(
                    pair,
                    X500Name("CN=Lofit MCP"),
                    minOf(now.plus(90, DAYS), ca.notAfter.toInstant()),
                )
                .addExtension(Extension.basicConstraints, true, BasicConstraints(false))
                .addExtension(Extension.keyUsage, true, KeyUsage(KeyUsage.digitalSignature))
                .addExtension(
                    Extension.extendedKeyUsage,
                    false,
                    ExtendedKeyUsage(KeyPurposeId.id_kp_serverAuth),
                )
                .addExtension(
                    Extension.subjectAlternativeName,
                    false,
                    GeneralNames(names.toTypedArray()),
                )
                .signedBy(signingKey)
        val password = charArrayOf()
        val keys =
            KeyStore.getInstance(KeyStore.getDefaultType()).apply {
                load(null)
                setKeyEntry("server", pair.private, password, arrayOf(leaf, ca))
            }
        val managers = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm())
        managers.init(keys, password)
        val sockets =
            SSLContext.getInstance("TLS")
                .apply { init(managers.keyManagers, null, null) }
                .socketFactory
        servers.put(local, Server(sockets, now.plus(60, DAYS)))
        return sockets
    }

    fun wrap(socket: Socket): SSLSocket {
        val secure =
            factory(socket.localAddress)
                .createSocket(socket, socket.inetAddress.hostAddress, socket.port, true)
                as SSLSocket
        secure.useClientMode = false
        secure.enabledProtocols = arrayOf("TLSv1.3", "TLSv1.2")
        secure.soTimeout = 5000
        return secure
    }
}
