package com.stastyle.fdex;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNotEquals;
import static org.junit.Assert.assertTrue;

import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

import java.io.File;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.security.KeyStore;
import java.security.SecureRandom;
import java.security.cert.X509Certificate;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLServerSocket;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManagerFactory;

public class PcCertTest {

    @Rule
    public TemporaryFolder folder = new TemporaryFolder();

    @Test
    public void makesAValidSelfSignedCertificate() throws Exception {
        long now = System.currentTimeMillis();
        PcCert.Identity id = PcCert.create(new SecureRandom(), now);
        X509Certificate c = id.cert();
        c.checkValidity();
        c.verify(c.getPublicKey());  // signed by its own key
        assertEquals(3, c.getVersion());
        assertEquals("CN=F-Dex", c.getSubjectX500Principal().getName());
        assertEquals(c.getSubjectX500Principal(), c.getIssuerX500Principal());
        assertEquals("SHA256withECDSA", c.getSigAlgName());
        assertEquals("EC", c.getPublicKey().getAlgorithm());
        assertTrue(c.getSerialNumber().signum() > 0);
        assertTrue(c.getNotAfter().getTime() > now + 19L * 365 * 24 * 3600 * 1000);
        assertTrue(id.fingerprint().matches("([0-9A-F]{2}:){31}[0-9A-F]{2}"));
    }

    @Test
    public void keepsTheSameCertificateFromOneRunToTheNext() throws Exception {
        File dir = new File(folder.getRoot(), "pc");
        PcCert.Identity first = PcCert.load(dir, new SecureRandom());
        PcCert.Identity again = PcCert.load(dir, new SecureRandom());
        assertArrayEquals(first.cert().getEncoded(), again.cert().getEncoded());
        assertArrayEquals(first.key().getEncoded(), again.key().getEncoded());
    }

    @Test
    public void makesANewOneWhenTheFilesAreDamaged() throws Exception {
        File dir = folder.getRoot();
        PcCert.Identity first = PcCert.load(dir, new SecureRandom());
        Files.write(new File(dir, "pc_cert.der").toPath(), new byte[]{1, 2, 3});
        PcCert.Identity again = PcCert.load(dir, new SecureRandom());
        assertNotEquals(first.fingerprint(), again.fingerprint());
        again.cert().checkValidity();
    }

    @Test
    public void aBrowserThatTrustsItCanTalkTls() throws Exception {
        PcCert.Identity id = PcCert.create(new SecureRandom(), System.currentTimeMillis());
        SSLContext server = PcCert.tls(id);

        KeyStore trust = KeyStore.getInstance(KeyStore.getDefaultType());
        trust.load(null, null);
        trust.setCertificateEntry("fdex", id.cert());
        TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tmf.init(trust);
        SSLContext client = SSLContext.getInstance("TLS");
        client.init(null, tmf.getTrustManagers(), null);

        try (SSLServerSocket ss = (SSLServerSocket) server.getServerSocketFactory().createServerSocket(0)) {
            CompletableFuture<Integer> got = CompletableFuture.supplyAsync(() -> {
                try (SSLSocket s = (SSLSocket) ss.accept()) {
                    InputStream in = s.getInputStream();
                    int b = in.read();
                    s.getOutputStream().write(b + 1);
                    s.getOutputStream().flush();
                    return b;
                } catch (Exception e) {
                    throw new RuntimeException(e);
                }
            });
            try (SSLSocket s = (SSLSocket) client.getSocketFactory().createSocket("127.0.0.1", ss.getLocalPort())) {
                s.startHandshake();
                assertEquals(id.cert(), s.getSession().getPeerCertificates()[0]);
                OutputStream out = s.getOutputStream();
                out.write(41);
                out.flush();
                assertEquals(42, s.getInputStream().read());
            }
            assertEquals(41, (int) got.get(5, TimeUnit.SECONDS));
        }
    }

    @Test
    public void derLengthsInEveryForm() {
        assertArrayEquals(new byte[]{0x04, 0x01, 0x07}, PcCert.tlv(0x04, new byte[]{7}));
        byte[] mid = PcCert.tlv(0x04, new byte[200]);
        assertArrayEquals(new byte[]{0x04, (byte) 0x81, (byte) 200}, new byte[]{mid[0], mid[1], mid[2]});
        byte[] big = PcCert.tlv(0x04, new byte[300]);
        assertArrayEquals(new byte[]{0x04, (byte) 0x82, 0x01, 0x2C}, new byte[]{big[0], big[1], big[2], big[3]});
    }
}
