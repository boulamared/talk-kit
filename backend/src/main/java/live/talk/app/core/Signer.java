package live.talk.app.core;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;
import org.springframework.stereotype.Component;

/** HMAC-signed random tokens, namespaced by purpose. */
@Component
public class Signer {
    private static final Base64.Encoder B64 = Base64.getUrlEncoder().withoutPadding();
    private final SecureRandom random = new SecureRandom();
    private final byte[] key;

    public Signer(AppProps props) {
        if (props.secret() == null || props.secret().isBlank()) {
            key = new byte[32];
            random.nextBytes(key);
        } else {
            key = props.secret().getBytes(StandardCharsets.UTF_8);
        }
    }

    public String newToken(String purpose) {
        byte[] bytes = new byte[18];
        random.nextBytes(bytes);
        String id = B64.encodeToString(bytes);
        return id + "." + mac(purpose, id);
    }

    /** The signature of a value the server already knows. */
    public String sign(String purpose, String value) {
        return mac(purpose, value);
    }

    public boolean valid(String purpose, String token) {
        if (token == null || token.length() > 100) return false;
        int dot = token.indexOf('.');
        if (dot < 1) return false;
        return MessageDigest.isEqual(
                mac(purpose, token.substring(0, dot)).getBytes(StandardCharsets.UTF_8),
                token.substring(dot + 1).getBytes(StandardCharsets.UTF_8));
    }

    private String mac(String purpose, String id) {
        try {
            Mac mac = Mac.getInstance("HmacSHA256");
            mac.init(new SecretKeySpec(key, "HmacSHA256"));
            return B64.encodeToString(mac.doFinal((purpose + ":" + id).getBytes(StandardCharsets.UTF_8)));
        } catch (GeneralSecurityException e) {
            throw new IllegalStateException(e);
        }
    }
}
