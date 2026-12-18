package com.activityassistant.security;

import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.*;
import com.nimbusds.jwt.*;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.*;

public final class SessionJwt {
    private static final String ISSUER = "activity-assistant";
    private final byte[] secret;

    public SessionJwt(String key) {
        if (key.isBlank()) {
            secret = new byte[32];
            new SecureRandom().nextBytes(secret);
        } else {
            secret = Base64.getDecoder().decode(key);
            if (secret.length != 32) throw new IllegalArgumentException("JWT_SECRET requires 32 bytes");
        }
    }

    public String issue(String id, Instant expires) {
        var claims = new JWTClaimsSet.Builder().issuer(ISSUER).subject(id)
                .issueTime(new Date()).expirationTime(Date.from(expires))
                .jwtID(UUID.randomUUID().toString()).build();
        var jwt = new SignedJWT(new JWSHeader.Builder(JWSAlgorithm.HS256).type(JOSEObjectType.JWT).build(), claims);
        try {
            jwt.sign(new MACSigner(secret));
            return jwt.serialize();
        } catch (JOSEException ex) {
            throw new IllegalStateException(ex);
        }
    }

    public Optional<String> subject(String token) {
        if (token == null || token.length() > 2048) return Optional.empty();
        try {
            var jwt = SignedJWT.parse(token);
            if (!JOSEObjectType.JWT.equals(jwt.getHeader().getType())
                    || !JWSAlgorithm.HS256.equals(jwt.getHeader().getAlgorithm())
                    || !jwt.verify(new MACVerifier(secret))) return Optional.empty();
            var claims = jwt.getJWTClaimsSet();
            Instant now = Instant.now();
            if (!ISSUER.equals(claims.getIssuer()) || claims.getSubject() == null || claims.getSubject().isBlank()
                    || claims.getJWTID() == null || claims.getJWTID().isBlank()
                    || claims.getIssueTime() == null || claims.getIssueTime().toInstant().isAfter(now.plusSeconds(30))
                    || claims.getExpirationTime() == null || !claims.getExpirationTime().after(claims.getIssueTime())
                    || !claims.getExpirationTime().toInstant().isAfter(now)
                    || (claims.getNotBeforeTime() != null && claims.getNotBeforeTime().toInstant().isAfter(now)))
                return Optional.empty();
            return Optional.of(claims.getSubject());
        } catch (java.text.ParseException | JOSEException | IllegalArgumentException ex) {
            return Optional.empty();
        }
    }
}
