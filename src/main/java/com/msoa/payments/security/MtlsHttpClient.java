package com.msoa.payments.security;
import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyFactory;
import java.security.KeyStore;
import java.security.PrivateKey;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.PKCS8EncodedKeySpec;
import java.time.Duration;
import java.util.Base64;
import java.util.logging.Logger;
/**
 * LAB 9 Problem 3: HTTP client used to call the Orders service.
 *
 * MTLS_ENABLED=true  : HTTPS with mutual TLS. Payments presents its own certificate
 *                      (CN=payments-service, signed by the team CA) and only trusts a server
 *                      certificate signed by the same CA whose name matches the URL (orders-service).
 * otherwise          : plain HttpClient (behaviour of Problems 1 and 2).
 *
 * Files (Kubernetes Secret mtls-payments-service mounted in MTLS_CERT_DIR, default /etc/mtls):
 *   tls.crt  certificate of payments-service      tls.key  its private key (PKCS#8 PEM)
 *   ca.crt   certificate of the team CA
 * Only the JDK is used: no keystore file to build, no extra dependency.
 */
public final class MtlsHttpClient {
    private static final Logger LOG = Logger.getLogger(MtlsHttpClient.class.getName());
    private static volatile HttpClient instance;
    private MtlsHttpClient() {
    }
    /** One client for the whole application: TLS connections are reused between requests. */
    public static HttpClient get() {
        HttpClient c = instance;
        if (c == null) {
            synchronized (MtlsHttpClient.class) {
                c = instance;
                if (c == null) {
                    c = create();
                    instance = c;
                }
            }
        }
        return c;
    }
    private static HttpClient create() {
        HttpClient.Builder builder = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5));
        if (!"true".equalsIgnoreCase(System.getenv("MTLS_ENABLED"))) {
            return builder.build();
        }
        String dir = System.getenv().getOrDefault("MTLS_CERT_DIR", "/etc/mtls");
        try {
            builder.sslContext(sslContext(Path.of(dir)));
            LOG.info("[Payments][mTLS] client certificate loaded from " + dir);
            return builder.build();
        } catch (Exception e) {
            // Fail closed: never fall back to plain HTTP when mTLS was asked for
            throw new IllegalStateException("[Payments][mTLS] cannot load certificates from " + dir, e);
        }
    }
    public static SSLContext sslContext(Path dir) throws Exception {
        CertificateFactory cf = CertificateFactory.getInstance("X.509");
        X509Certificate cert;
        X509Certificate ca;
        try (var in = Files.newInputStream(dir.resolve("tls.crt"))) {
            cert = (X509Certificate) cf.generateCertificate(in);
        }
        try (var in = Files.newInputStream(dir.resolve("ca.crt"))) {
            ca = (X509Certificate) cf.generateCertificate(in);
        }
        PrivateKey key = readPkcs8Key(dir.resolve("tls.key"));
        // Who we are: our certificate + private key
        KeyStore identity = KeyStore.getInstance("PKCS12");
            identity.load(null, null);
        char[] pass = new char[0];
        identity.setKeyEntry("payments-service", key, pass, new Certificate[]{cert});
        KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        kmf.init(identity, pass);
        // Whom we trust: the team CA only (not the default JDK list)
        KeyStore trust = KeyStore.getInstance("PKCS12");
        trust.load(null, null);
        trust.setCertificateEntry("msoa-team-ca", ca);
        TrustManagerFactory tmf =
                TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tmf.init(trust);
        SSLContext ctx = SSLContext.getInstance("TLS");
        ctx.init(kmf.getKeyManagers(), tmf.getTrustManagers(), null);
        return ctx;
    }
    private static PrivateKey readPkcs8Key(Path file) throws Exception {
        String pem = Files.readString(file, StandardCharsets.US_ASCII);
        if (!pem.contains("BEGIN PRIVATE KEY")) {
            throw new IllegalArgumentException("tls.key must be a PKCS#8 PEM key (BEGIN PRIVATE KEY)");
        }
        String base64 = pem.replaceAll("-----[^-]+-----", "").replaceAll("\\s", "");
        byte[] der = Base64.getDecoder().decode(base64);
        return KeyFactory.getInstance("RSA").generatePrivate(new PKCS8EncodedKeySpec(der));
    }
}
