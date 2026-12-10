package com.anthony.cryptointerpreter.publisher;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.time.Instant;
import java.time.ZoneOffset;
import java.time.format.DateTimeFormatter;
import java.util.HexFormat;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

/**
 * Pure JDK 21 AWS Signature Version 4 (AWS4-HMAC-SHA256) signer for S3-compatible PUT requests
 * such as Cloudflare R2, avoiding heavy cloud SDK dependencies for a two-file daily upload.
 */
public final class AwsSigV4Signer {

    private static final String ALGORITHM = "AWS4-HMAC-SHA256";
    private static final String SERVICE = "s3";
    private static final DateTimeFormatter AMZ_DATE_FMT =
            DateTimeFormatter.ofPattern("yyyyMMdd'T'HHmmss'Z'").withZone(ZoneOffset.UTC);
    private static final DateTimeFormatter DATE_STAMP_FMT =
            DateTimeFormatter.ofPattern("yyyyMMdd").withZone(ZoneOffset.UTC);

    private AwsSigV4Signer() {
    }

    public record SignedHeaders(
            String authorization,
            String amzDate,
            String payloadSha256
    ) {
    }

    public static SignedHeaders signPut(URI uri,
                                        byte[] payload,
                                        String contentType,
                                        String cacheControl,
                                        String region,
                                        String accessKeyId,
                                        String secretAccessKey,
                                        Instant timestamp) {
        String amzDate = AMZ_DATE_FMT.format(timestamp);
        String dateStamp = DATE_STAMP_FMT.format(timestamp);
        String payloadHash = sha256Hex(payload);
        String host = resolveHostHeader(uri);

        TreeMap<String, String> canonicalHeadersMap = new TreeMap<>();
        if (cacheControl != null && !cacheControl.isBlank()) {
            canonicalHeadersMap.put("cache-control", cacheControl.trim());
        }
        canonicalHeadersMap.put("content-type", contentType.trim());
        canonicalHeadersMap.put("host", host);
        canonicalHeadersMap.put("x-amz-content-sha256", payloadHash);
        canonicalHeadersMap.put("x-amz-date", amzDate);

        String canonicalHeaders = canonicalHeadersMap.entrySet().stream()
                .map(e -> e.getKey() + ":" + e.getValue() + "\n")
                .collect(Collectors.joining());

        String signedHeaders = String.join(";", canonicalHeadersMap.keySet());
        String canonicalUri = encodePath(uri.getRawPath());

        String canonicalRequest = String.join("\n",
                "PUT",
                canonicalUri,
                "",
                canonicalHeaders,
                signedHeaders,
                payloadHash
        );

        String credentialScope = dateStamp + "/" + region + "/" + SERVICE + "/aws4_request";
        String stringToSign = String.join("\n",
                ALGORITHM,
                amzDate,
                credentialScope,
                sha256Hex(canonicalRequest.getBytes(StandardCharsets.UTF_8))
        );

        byte[] signingKey = deriveSigningKey(secretAccessKey, dateStamp, region);
        String signature = HexFormat.of().formatHex(hmacSha256(signingKey, stringToSign));

        String authorization = String.format(
                "%s Credential=%s/%s, SignedHeaders=%s, Signature=%s",
                ALGORITHM, accessKeyId, credentialScope, signedHeaders, signature
        );

        return new SignedHeaders(authorization, amzDate, payloadHash);
    }

    private static byte[] deriveSigningKey(String secretKey, String dateStamp, String region) {
        byte[] kSecret = ("AWS4" + secretKey).getBytes(StandardCharsets.UTF_8);
        byte[] kDate = hmacSha256(kSecret, dateStamp);
        byte[] kRegion = hmacSha256(kDate, region);
        byte[] kService = hmacSha256(kRegion, SERVICE);
        return hmacSha256(kService, "aws4_request");
    }

    private static byte[] hmacSha256(byte[] key, String data) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return mac.doFinal(data.getBytes(StandardCharsets.UTF_8));
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to compute HMAC-SHA256", ex);
        }
    }

    static String sha256Hex(byte[] bytes) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(md.digest(bytes));
        } catch (Exception ex) {
            throw new IllegalStateException("Failed to compute SHA-256", ex);
        }
    }

    private static String resolveHostHeader(URI uri) {
        int port = uri.getPort();
        boolean defaultPort = port == -1
                || ("https".equalsIgnoreCase(uri.getScheme()) && port == 443)
                || ("http".equalsIgnoreCase(uri.getScheme()) && port == 80);
        return defaultPort ? uri.getHost() : uri.getHost() + ":" + port;
    }

    private static String encodePath(String rawPath) {
        if (rawPath == null || rawPath.isEmpty()) return "/";
        return rawPath.startsWith("/") ? rawPath : "/" + rawPath;
    }
}
