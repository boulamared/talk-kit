package live.talk.app.agent;

import com.fasterxml.jackson.databind.JsonNode;
import dev.langchain4j.model.chat.request.json.JsonObjectSchema;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;
import live.talk.app.services.GameService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

/**
 * The AI's side of tic-tac-toe. The model sees the board and calls play_move with a cell and a short line;
 * GameService checks the move, and a refused one goes back to the model with the reason. The model plays as it
 * thinks, so it can lose. Only if no model can be reached does the app pick a free cell, and it says so.
 */
@Component
public class GamePlayer {
    private static final Logger log = LoggerFactory.getLogger(GamePlayer.class);
    static final int MAX_SAY = 140;
    static final String OFFLINE = "The AI can't be reached right now, so the app picked a free cell for it.";

    private final ScreenDirector screens;
    private final AgentService agent;

    public GamePlayer(ScreenDirector screens, AgentService agent) {
        this.screens = screens;
        this.agent = agent;
    }

    public record Move(int cell, String says, boolean byModel) {}

    public Move choose(GameService.Game game) {
        List<Integer> free = game.free();
        if (agent.model() != null) {
            try {
                JsonObjectSchema schema = JsonObjectSchema.builder()
                        .addIntegerProperty("cell", "The free cell you play, 1 to 9")
                        .addStringProperty("say", "One short, playful line to the person about your move, at most 20 words")
                        .required("cell", "say").build();
                JsonNode answer = screens.ask("You are the AI in a friendly game of tic-tac-toe at a tech conference. You play O, the person plays X.",
                        "play_move", schema, brief(game), move -> problem(move, free));
                if (answer != null) return new Move(answer.path("cell").asInt(), answer.path("say").asText().strip(), true);
            } catch (RuntimeException e) {
                log.warn("Game move failed: {}", ModelFailure.describe(e));
            }
        }
        return new Move(free.get(ThreadLocalRandom.current().nextInt(free.size())), OFFLINE, false);
    }

    static String brief(GameService.Game game) {
        StringBuilder board = new StringBuilder("The board, cells numbered 1 to 9 row by row (a dot is free):\n");
        for (int row = 0; row < 3; row++) {
            for (int col = 0; col < 3; col++) {
                int i = row * 3 + col;
                String mark = game.cells().get(i);
                board.append(mark.isEmpty() ? String.valueOf(i + 1) : mark).append(col < 2 ? " | " : "\n");
            }
        }
        return board + "Free cells: " + game.free() + ".\nIt is your turn. Try to win: complete a line of three O if you can, "
                + "otherwise block a line where X has two. Call play_move with one free cell and a short playful line in " + game.language() + ".";
    }

    static String problem(JsonNode move, List<Integer> free) {
        if (!move.path("cell").canConvertToInt()) return "cell must be a number from 1 to 9";
        int cell = move.path("cell").asInt();
        if (!free.contains(cell)) return "cell " + cell + " is not free; the free cells are " + free;
        String say = move.path("say").asText("").strip();
        if (say.isEmpty() || say.length() > MAX_SAY) return "say must be one short line";
        return null;
    }
}
