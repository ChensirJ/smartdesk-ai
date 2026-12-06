package com.smartdesk.ai.security;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.smartdesk.ai.config.AiProperties;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Component;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

/**
 * 轻量级无依赖 HMAC-SHA256 JWT 工具（签发与验签）
 */
@Component
@RequiredArgsConstructor
public class JwtTokenUtil {

    private final AiProperties aiProperties;
    private final ObjectMapper objectMapper;

    public String generateToken(AuthUser user) {
        try {
            String header = base64Url(objectMapper.writeValueAsBytes(Map.of("alg", "HS256", "typ", "JWT")));
            long nowSec = System.currentTimeMillis() / 1000L;
            long expSec = nowSec + aiProperties.getAuth().getExpireHours() * 3600L;

            Map<String, Object> claims = new LinkedHashMap<>();
            claims.put("sub", user.getUsername());
            claims.put("name", user.getDisplayName());
            claims.put("role", user.getRole());
            claims.put("dept", user.getDepartment());
            claims.put("iat", nowSec);
            claims.put("exp", expSec);

            String payload = base64Url(objectMapper.writeValueAsBytes(claims));
            String signature = sign(header + "." + payload);
            return header + "." + payload + "." + signature;
        } catch (Exception e) {
            throw new RuntimeException("生成 JWT 失败", e);
        }
    }

    @SuppressWarnings("unchecked")
    public Optional<AuthUser> parseToken(String token) {
        if (token == null || token.isBlank()) {
            return Optional.empty();
        }
        try {
            String[] parts = token.split("\\.");
            if (parts.length != 3) {
                return Optional.empty();
            }
            String expectedSig = sign(parts[0] + "." + parts[1]);
            if (!MessageDigest.isEqual(
                    expectedSig.getBytes(StandardCharsets.UTF_8),
                    parts[2].getBytes(StandardCharsets.UTF_8))) {
                return Optional.empty();
            }
            byte[] payloadBytes = Base64.getUrlDecoder().decode(parts[1]);
            Map<String, Object> claims = objectMapper.readValue(payloadBytes, Map.class);
            long exp = ((Number) claims.getOrDefault("exp", 0L)).longValue();
            if (System.currentTimeMillis() / 1000L > exp) {
                return Optional.empty();
            }
            return Optional.of(AuthUser.builder()
                    .username(String.valueOf(claims.get("sub")))
                    .displayName(String.valueOf(claims.getOrDefault("name", claims.get("sub"))))
                    .role(String.valueOf(claims.getOrDefault("role", "USER")))
                    .department(String.valueOf(claims.getOrDefault("dept", "ALL")))
                    .build());
        } catch (Exception e) {
            return Optional.empty();
        }
    }

    public static String sha256Hex(String raw) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(raw.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (byte b : digest) {
                sb.append(String.format("%02x", b));
            }
            return sb.toString();
        } catch (Exception e) {
            throw new RuntimeException(e);
        }
    }

    private String sign(String content) throws Exception {
        Mac mac = Mac.getInstance("HmacSHA256");
        byte[] keyBytes = aiProperties.getAuth().getJwtSecret().getBytes(StandardCharsets.UTF_8);
        mac.init(new SecretKeySpec(keyBytes, "HmacSHA256"));
        return base64Url(mac.doFinal(content.getBytes(StandardCharsets.UTF_8)));
    }

    private String base64Url(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }
}
