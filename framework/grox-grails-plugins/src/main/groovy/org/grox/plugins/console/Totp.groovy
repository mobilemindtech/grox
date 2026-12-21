package org.grox.plugins.console

import groovy.transform.CompileStatic

import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import java.security.MessageDigest
import java.security.SecureRandom

/**
 * TOTP (RFC 6238) com HMAC-SHA1, 6 dígitos e passo de 30 s: o formato do Google Authenticator, do Microsoft
 * Authenticator e dos demais apps autenticadores. O segredo é Base32 (RFC 4648), como o app espera ao digitar a
 * chave de configuração ou ler o QR code ({@code otpauth://totp/...}).
 */
@CompileStatic
class Totp {

    static final int DIGITS = 6
    static final int PERIOD = 30
    private static final String ALPHABET = 'ABCDEFGHIJKLMNOPQRSTUVWXYZ234567'
    private static final SecureRandom RANDOM = new SecureRandom()

    /** Segredo novo de 160 bits (o tamanho do HMAC-SHA1), em Base32. */
    static String newSecret() {
        byte[] b = new byte[20]
        RANDOM.nextBytes(b)
        encode(b)
    }

    static long step(long epochMillis) {
        Math.floorDiv(epochMillis, PERIOD * 1000L)
    }

    /** Código de {@code digits} dígitos do passo {@code step}. */
    static String code(byte[] key, long step, int digits = DIGITS) {
        Mac mac = Mac.getInstance('HmacSHA1')
        mac.init(new SecretKeySpec(key, 'HmacSHA1'))
        byte[] h = mac.doFinal(java.nio.ByteBuffer.allocate(8).putLong(step).array())
        int o = h[h.length - 1] & 0x0f
        int bin = ((h[o] & 0x7f) << 24) | ((h[o + 1] & 0xff) << 16) | ((h[o + 2] & 0xff) << 8) | (h[o + 3] & 0xff)
        String s = Integer.toString(bin % (int) Math.pow(10, digits))
        s.padLeft(digits, '0')
    }

    /**
     * Passo em que {@code typed} vale, aceitando um passo antes e um depois (relógio do celular adiantado ou
     * atrasado até 30 s), ou -1. A comparação não depende de onde os dígitos diferem.
     */
    static long matchingStep(String secret, String typed, long epochMillis) {
        if (secret == null || typed == null) return -1
        String c = typed.replaceAll(/\s/, '')
        if (!(c ==~ /\d{6}/)) return -1
        byte[] key = decode(secret)
        if (key.length == 0) return -1
        long now = step(epochMillis)
        for (long s = now - 1; s <= now + 1; s++) {
            if (MessageDigest.isEqual(code(key, s).bytes, c.bytes)) return s
        }
        -1
    }

    /** {@code otpauth://totp/...}: o que o QR code de cadastro carrega. */
    static String uri(String issuer, String account, String secret) {
        String label = enc(issuer) + ':' + enc(account)
        "otpauth://totp/${label}?secret=${secret}&issuer=${enc(issuer)}&algorithm=SHA1&digits=${DIGITS}&period=${PERIOD}".toString()
    }

    private static String enc(String s) {
        URLEncoder.encode(s, 'UTF-8').replace('+', '%20')
    }

    static String encode(byte[] data) {
        StringBuilder sb = new StringBuilder()
        int buffer = 0, bits = 0
        for (byte b : data) {
            buffer = (buffer << 8) | (b & 0xff)
            bits += 8
            while (bits >= 5) {
                sb.append(ALPHABET.charAt((buffer >> (bits - 5)) & 31))
                bits -= 5
            }
        }
        if (bits > 0) sb.append(ALPHABET.charAt((buffer << (5 - bits)) & 31))
        sb.toString()
    }

    /** Base32 sem padding, sem diferença de maiúsculas e ignorando espaços e hífens (como o app mostra a chave). */
    static byte[] decode(String s) {
        String t = s.toUpperCase().replaceAll(/[\s=-]/, '')
        def out = new ByteArrayOutputStream()
        int buffer = 0, bits = 0
        for (char ch : t.toCharArray()) {
            int v = ALPHABET.indexOf((int) ch)
            if (v < 0) return new byte[0]
            buffer = (buffer << 5) | v
            bits += 5
            if (bits >= 8) {
                out.write((buffer >> (bits - 8)) & 0xff)
                bits -= 8
            }
        }
        out.toByteArray()
    }
}
