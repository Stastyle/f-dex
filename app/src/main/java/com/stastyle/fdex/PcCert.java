package com.stastyle.fdex;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.security.GeneralSecurityException;
import java.security.KeyFactory;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.PrivateKey;
import java.security.SecureRandom;
import java.security.Signature;
import java.security.cert.Certificate;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.security.spec.ECGenParameterSpec;
import java.security.spec.PKCS8EncodedKeySpec;
import java.text.SimpleDateFormat;
import java.util.Date;
import java.util.Locale;
import java.util.TimeZone;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;

/**
 * The phone's own TLS certificate for DeX on a computer: an EC P-256 key and a self-signed
 * certificate for it, made on the phone the first time and kept in the app's private files, so
 * the browser's "proceed anyway" holds from one session to the next. No outside authority knows
 * it, hence the browser's warning the first time. Plain Java (the certificate is written in DER
 * by hand), so it is unit-tested.
 */
final class PcCert {

    static final String NAME = "F-Dex";
    private static final String KEY_FILE = "pc_key.der";
    private static final String CERT_FILE = "pc_cert.der";
    private static final long DAY_MS = 24L * 60 * 60 * 1000;
    /** ecdsa-with-SHA256, 1.2.840.10045.4.3.2 */
    private static final byte[] ECDSA_SHA256 = {0x2A, (byte) 0x86, 0x48, (byte) 0xCE, 0x3D, 0x04, 0x03, 0x02};
    /** commonName, 2.5.4.3 */
    private static final byte[] COMMON_NAME = {0x55, 0x04, 0x03};

    private PcCert() {
    }

    record Identity(PrivateKey key, X509Certificate cert) {
        /** The certificate's SHA-256 fingerprint, as browsers show it: "AB:12:...". */
        String fingerprint() {
            try {
                byte[] d = MessageDigest.getInstance("SHA-256").digest(cert.getEncoded());
                StringBuilder sb = new StringBuilder(d.length * 3);
                for (byte b : d) {
                    if (sb.length() > 0) sb.append(':');
                    sb.append(String.format(Locale.ROOT, "%02X", b & 0xFF));
                }
                return sb.toString();
            } catch (GeneralSecurityException e) {
                return "";
            }
        }
    }

    /** The identity kept in {@code dir}, made (and kept) first if there is none or it expired. */
    static Identity load(File dir, SecureRandom random) throws GeneralSecurityException, IOException {
        File keyFile = new File(dir, KEY_FILE), certFile = new File(dir, CERT_FILE);
        if (keyFile.isFile() && certFile.isFile()) {
            try {
                PrivateKey key = KeyFactory.getInstance("EC")
                        .generatePrivate(new PKCS8EncodedKeySpec(Files.readAllBytes(keyFile.toPath())));
                X509Certificate cert = (X509Certificate) CertificateFactory.getInstance("X.509")
                        .generateCertificate(new ByteArrayInputStream(Files.readAllBytes(certFile.toPath())));
                cert.checkValidity();
                return new Identity(key, cert);
            } catch (GeneralSecurityException | IOException e) {
                // Damaged or expired: make a new one below.
            }
        }
        Identity id = create(random, System.currentTimeMillis());
        if (!dir.isDirectory() && !dir.mkdirs()) throw new IOException("cannot make " + dir);
        File tmpKey = new File(dir, KEY_FILE + ".tmp"), tmpCert = new File(dir, CERT_FILE + ".tmp");
        Files.write(tmpKey.toPath(), id.key().getEncoded());
        Files.write(tmpCert.toPath(), id.cert().getEncoded());
        Files.move(tmpKey.toPath(), keyFile.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        Files.move(tmpCert.toPath(), certFile.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        return id;
    }

    /** A new key and a self-signed certificate for it, valid from a day before {@code nowMs} for 20 years. */
    static Identity create(SecureRandom random, long nowMs) throws GeneralSecurityException {
        KeyPairGenerator gen = KeyPairGenerator.getInstance("EC");
        gen.initialize(new ECGenParameterSpec("secp256r1"), random);
        KeyPair pair = gen.generateKeyPair();

        byte[] serial = new byte[16];
        random.nextBytes(serial);
        serial[0] &= 0x7F;  // positive
        if (serial[0] == 0) serial[0] = 1;  // and in its shortest form, as DER wants
        byte[] algorithm = seq(tlv(0x06, ECDSA_SHA256));
        byte[] name = seq(tlv(0x31, seq(tlv(0x06, COMMON_NAME), tlv(0x0C, NAME.getBytes(StandardCharsets.UTF_8)))));
        byte[] validity = seq(time(nowMs - DAY_MS), time(nowMs + 20 * 365 * DAY_MS));
        byte[] tbs = seq(
                tlv(0xA0, tlv(0x02, new byte[]{2})),  // version 3
                tlv(0x02, serial),
                algorithm,
                name,
                validity,
                name,
                pair.getPublic().getEncoded());  // SubjectPublicKeyInfo

        Signature signer = Signature.getInstance("SHA256withECDSA");
        signer.initSign(pair.getPrivate(), random);
        signer.update(tbs);
        byte[] sig = signer.sign();
        byte[] bits = new byte[sig.length + 1];  // no unused bits
        System.arraycopy(sig, 0, bits, 1, sig.length);
        byte[] der = seq(tbs, algorithm, tlv(0x03, bits));

        X509Certificate cert = (X509Certificate) CertificateFactory.getInstance("X.509")
                .generateCertificate(new ByteArrayInputStream(der));
        return new Identity(pair.getPrivate(), cert);
    }

    /** A TLS server context that presents {@code id}. */
    static SSLContext tls(Identity id) throws GeneralSecurityException, IOException {
        char[] none = new char[0];
        KeyStore store = KeyStore.getInstance(KeyStore.getDefaultType());
        store.load(null, null);
        store.setKeyEntry("fdex", id.key(), none, new Certificate[]{id.cert()});
        KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        kmf.init(store, none);
        SSLContext ctx = SSLContext.getInstance("TLS");
        ctx.init(kmf.getKeyManagers(), null, null);
        return ctx;
    }

    /** UTCTime before 2050, GeneralizedTime from then on (RFC 5280, 4.1.2.5). */
    private static byte[] time(long ms) {
        SimpleDateFormat year = new SimpleDateFormat("yyyy", Locale.ROOT);
        year.setTimeZone(TimeZone.getTimeZone("UTC"));
        boolean utc = Integer.parseInt(year.format(new Date(ms))) < 2050;
        SimpleDateFormat f = new SimpleDateFormat(utc ? "yyMMddHHmmss'Z'" : "yyyyMMddHHmmss'Z'", Locale.ROOT);
        f.setTimeZone(TimeZone.getTimeZone("UTC"));
        return tlv(utc ? 0x17 : 0x18, f.format(new Date(ms)).getBytes(StandardCharsets.US_ASCII));
    }

    private static byte[] seq(byte[]... parts) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        for (byte[] p : parts) out.write(p, 0, p.length);
        return tlv(0x30, out.toByteArray());
    }

    /** One DER element: its tag, its length (short or long form) and its contents. */
    static byte[] tlv(int tag, byte[] value) {
        int n = value.length;
        byte[] len;
        if (n < 0x80) {
            len = new byte[]{(byte) n};
        } else if (n < 0x100) {
            len = new byte[]{(byte) 0x81, (byte) n};
        } else if (n < 0x10000) {
            len = new byte[]{(byte) 0x82, (byte) (n >> 8), (byte) n};
        } else {
            len = new byte[]{(byte) 0x83, (byte) (n >> 16), (byte) (n >> 8), (byte) n};
        }
        byte[] out = new byte[1 + len.length + n];
        out[0] = (byte) tag;
        System.arraycopy(len, 0, out, 1, len.length);
        System.arraycopy(value, 0, out, 1 + len.length, n);
        return out;
    }
}
