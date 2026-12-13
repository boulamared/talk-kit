package live.talk.app.services;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Locale;
import live.talk.app.core.AppProps;
import live.talk.app.core.Changes;
import live.talk.app.core.Signer;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Service;

/**
 * The event lock. When it is on, the app answers only to devices that presented the event code (which is
 * inside the QR code) while the speaker has the doors open, and to screens unlocked with the speaker key.
 * A pass is a signature of the code, so a new code turns every earlier pass into nothing.
 */
@Service
public class DoorService {
    /** What an admitted screen is told, so it can draw the right QR code. code is null when the lock is off. */
    public record Door(boolean locked, boolean open, String code) {}

    /** No 0/O, 1/I/L, so the code can be read off a screen and typed. */
    private static final String ALPHABET = "23456789ABCDEFGHJKMNPQRSTUVWXYZ";
    private static final int LENGTH = 8;

    private final boolean locked;
    private final String speakerKey;
    private final Signer signer;
    private final JdbcClient db;
    private final Changes changes;
    private final SecureRandom random = new SecureRandom();
    private volatile Door door;

    public DoorService(@Value("${app.event-lock:false}") boolean locked, AppProps props, Signer signer, JdbcClient db,
                       Changes changes) {
        this.locked = locked;
        this.speakerKey = props.speakerKey();
        this.signer = signer;
        this.db = db;
        this.changes = changes;
        if (locked && (speakerKey == null || speakerKey.isBlank()))
            LoggerFactory.getLogger(DoorService.class)
                    .warn("The event lock is on and SPEAKER_KEY is empty: nobody can open the doors.");
    }

    public boolean locked() {
        return locked;
    }

    public Door door() {
        return locked ? stored() : new Door(false, true, null);
    }

    /** Whether a device holding these two cookies (either may be null) may use the app right now. */
    public boolean admits(String doorPass, String stagePass) {
        if (!locked || isStagePass(stagePass)) return true;
        return stored().open() && isDoorPass(doorPass);
    }

    /** Whether this is the pass for the current code, whatever the doors are doing. */
    public boolean isDoorPass(String pass) {
        return locked && same(signer.sign("door", stored().code()), pass);
    }

    public boolean isStagePass(String pass) {
        return hasSpeakerKey() && same(signer.sign("stage", speakerKey), pass);
    }

    /** Whether this is the current code, however it was typed. Says nothing about the doors. */
    public boolean isCode(String typed) {
        if (!locked || typed == null || typed.length() > 40) return false;
        return same(stored().code(), typed.replaceAll("[\\s-]", "").toUpperCase(Locale.ROOT));
    }

    public boolean isSpeakerKey(String given) {
        return hasSpeakerKey() && same(speakerKey, given);
    }

    /** The pass for the current code. It admits only while the doors are open. */
    public String doorPass() {
        return signer.sign("door", stored().code());
    }

    public String stagePass() {
        return signer.sign("stage", speakerKey);
    }

    public synchronized void setOpen(boolean open) {
        Door now = stored();
        save(new Door(true, open, now.code()));
    }

    /** A new code: every phone and MCP client that used the old one is out. */
    public synchronized void newCode() {
        save(new Door(true, stored().open(), randomCode()));
    }

    private Door stored() {
        Door known = door;
        if (known != null) return known;
        synchronized (this) {
            if (door == null) {
                door = db.sql("SELECT code, is_open FROM door WHERE id = 1")
                        .query((rs, i) -> new Door(true, rs.getInt(2) == 1, rs.getString(1))).optional()
                        .orElseGet(() -> {
                            String code = randomCode();
                            db.sql("INSERT INTO door (id, code, is_open) VALUES (1, ?, 0)").param(code).update();
                            return new Door(true, false, code);
                        });
            }
            return door;
        }
    }

    private void save(Door next) {
        db.sql("UPDATE door SET code = ?, is_open = ? WHERE id = 1").params(next.code(), next.open() ? 1 : 0).update();
        door = next;
        changes.bump();
    }

    private String randomCode() {
        StringBuilder code = new StringBuilder(LENGTH);
        for (int i = 0; i < LENGTH; i++) code.append(ALPHABET.charAt(random.nextInt(ALPHABET.length())));
        return code.toString();
    }

    private boolean hasSpeakerKey() {
        return speakerKey != null && !speakerKey.isBlank();
    }

    private static boolean same(String expected, String given) {
        return given != null && MessageDigest.isEqual(expected.getBytes(StandardCharsets.UTF_8),
                given.getBytes(StandardCharsets.UTF_8));
    }
}
