package app.pixsync;

import java.io.*;
import java.security.*;
import java.security.spec.KeySpec;
import javax.crypto.*;
import javax.crypto.spec.*;

/** Encrypted, length-prefixed frames. Keys come from the pairing code. */
final class Crypto {
    static final int MAX_FRAME = 2 * 1024 * 1024;

    static byte[] masterKey(String code) throws GeneralSecurityException {
        String clean = code.toUpperCase(java.util.Locale.ROOT).replaceAll("[^A-Z0-9]", "");
        KeySpec spec = new PBEKeySpec(clean.toCharArray(), "pixsync-v1".getBytes(), 100000, 256);
        return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).getEncoded();
    }

    static String newCode() {
        String abc = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
        SecureRandom r = new SecureRandom();
        StringBuilder s = new StringBuilder();
        for (int i = 0; i < 10; i++) {
            if (i == 5) s.append('-');
            s.append(abc.charAt(r.nextInt(abc.length())));
        }
        return s.toString();
    }

    static final class Channel {
        private final DataInputStream in;
        private final DataOutputStream out;
        private final SecretKeySpec readKey, writeKey;
        private long readCount, writeCount;

        Channel(InputStream i, OutputStream o, byte[] master) throws IOException, GeneralSecurityException {
            in = new DataInputStream(new BufferedInputStream(i, 65536));
            out = new DataOutputStream(new BufferedOutputStream(o, 65536));
            byte[] magic = new byte[4];
            in.readFully(magic);
            if (!"PXS1".equals(new String(magic, "US-ASCII"))) throw new IOException("Not a PixSync client");
            byte[] client = new byte[16], server = new byte[16];
            in.readFully(client);
            new SecureRandom().nextBytes(server);
            out.write(server);
            out.flush();
            readKey = derive(master, "c2s", client, server);
            writeKey = derive(master, "s2c", client, server);
        }

        private static SecretKeySpec derive(byte[] master, String label, byte[] c, byte[] s) throws GeneralSecurityException {
            Mac m = Mac.getInstance("HmacSHA256");
            m.init(new SecretKeySpec(master, "HmacSHA256"));
            m.update(label.getBytes());
            m.update(c);
            m.update(s);
            return new SecretKeySpec(m.doFinal(), "AES");
        }

        private static byte[] crypt(int mode, SecretKeySpec key, long count, byte[] data, int len) throws GeneralSecurityException {
            byte[] nonce = new byte[12];
            for (int i = 0; i < 8; i++) nonce[11 - i] = (byte) (count >>> (8 * i));
            Cipher c = Cipher.getInstance("AES/GCM/NoPadding");
            c.init(mode, key, new GCMParameterSpec(128, nonce));
            return c.doFinal(data, 0, len);
        }

        /** Returns the plaintext: byte 0 is the type (0 = JSON, 1 = file data). */
        byte[] read() throws IOException, GeneralSecurityException {
            int n = in.readInt();
            if (n < 17 || n > MAX_FRAME) throw new IOException("Bad frame");
            byte[] b = new byte[n];
            in.readFully(b);
            return crypt(Cipher.DECRYPT_MODE, readKey, readCount++, b, n);
        }

        void write(int type, byte[] data, int len) throws IOException, GeneralSecurityException {
            byte[] plain = new byte[len + 1];
            plain[0] = (byte) type;
            System.arraycopy(data, 0, plain, 1, len);
            byte[] enc = crypt(Cipher.ENCRYPT_MODE, writeKey, writeCount++, plain, plain.length);
            out.writeInt(enc.length);
            out.write(enc);
        }

        void flush() throws IOException { out.flush(); }
    }
}
