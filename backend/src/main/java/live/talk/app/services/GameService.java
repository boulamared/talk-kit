package live.talk.app.services;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import live.talk.app.core.RuleException;
import live.talk.app.core.Trace;
import org.springframework.stereotype.Service;

/**
 * Tic-tac-toe against the AI, one game per person, kept in memory. The person plays X and goes first; the AI
 * plays O. The board, whose turn it is and who won are decided here, in code: the model only chooses a cell,
 * and a cell that is taken, out of range or played out of turn is refused whoever asks.
 */
@Service
public class GameService {
    public static final String YOUR_TURN = "your_turn", AI_TURN = "ai_turn", WON = "won", LOST = "lost", DRAW = "draw";
    private static final int[][] LINES = {{0, 1, 2}, {3, 4, 5}, {6, 7, 8}, {0, 3, 6}, {1, 4, 7}, {2, 5, 8}, {0, 4, 8}, {2, 4, 6}};
    private static final int MAX_GAMES = 5000;

    /**
     * cells: nine marks, "X", "O" or "", row by row. line: the winning cells (1 to 9), empty until someone wins.
     * says: the AI's line about its last move, or null. language: the one the person chose to play in.
     */
    public record Game(String id, List<String> cells, String status, List<Integer> line, String says, String language) {
        public boolean over() {
            return status.equals(WON) || status.equals(LOST) || status.equals(DRAW);
        }

        /** The free cells, numbered 1 to 9. */
        public List<Integer> free() {
            List<Integer> free = new ArrayList<>();
            for (int i = 0; i < 9; i++) if (cells.get(i).isEmpty()) free.add(i + 1);
            return free;
        }
    }

    private final Trace trace;
    private final Map<String, Game> games = new LinkedHashMap<>(16, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Game> eldest) {
            return size() > MAX_GAMES;
        }
    };

    public GameService(Trace trace) {
        this.trace = trace;
    }

    public static final List<String> LANGUAGES = List.of("English", "French", "Arabic");

    public synchronized Game start(String sessionId, String language) {
        Game game = new Game(UUID.randomUUID().toString().substring(0, 8), List.of("", "", "", "", "", "", "", "", ""),
                YOUR_TURN, List.of(), null, LANGUAGES.contains(language) ? language : "English");
        games.put(sessionId, game);
        trace.log("GameService", "start_game", true);
        return game;
    }

    /** The person's latest game, or null. */
    public synchronized Game last(String sessionId) {
        return games.get(sessionId);
    }

    public synchronized Game current(String sessionId, String gameId) {
        Game game = games.get(sessionId);
        if (game == null || !game.id().equals(gameId)) throw new RuleException("That game has ended. Start a new one.");
        return game;
    }

    /** The person's move, as X. */
    public synchronized Game play(String sessionId, String gameId, int cell) {
        return place(sessionId, gameId, cell, "X", YOUR_TURN, null);
    }

    /** The AI's move, as O, with its line about it. */
    public synchronized Game answer(String sessionId, String gameId, int cell, String says) {
        return place(sessionId, gameId, cell, "O", AI_TURN, says);
    }

    private Game place(String sessionId, String gameId, int cell, String mark, String turn, String says) {
        Game game = current(sessionId, gameId);
        boolean ok = game.status().equals(turn) && cell >= 1 && cell <= 9 && game.cells().get(cell - 1).isEmpty();
        trace.log("GameService", mark.equals("X") ? "play_cell" : "ai_cell", ok);
        if (!game.status().equals(turn)) throw new RuleException(game.over() ? "The game is over." : "It is not that player's turn.");
        if (cell < 1 || cell > 9) throw new RuleException("Cells are numbered 1 to 9.");
        if (!ok) throw new RuleException("Cell " + cell + " is taken.");
        String[] cells = game.cells().toArray(String[]::new);
        cells[cell - 1] = mark;
        List<Integer> line = winning(cells, mark);
        String status = !line.isEmpty() ? (mark.equals("X") ? WON : LOST)
                : Arrays.stream(cells).noneMatch(String::isEmpty) ? DRAW
                : mark.equals("X") ? AI_TURN : YOUR_TURN;
        Game next = new Game(game.id(), List.of(cells), status, line, mark.equals("O") ? says : null, game.language());
        games.put(sessionId, next);
        return next;
    }

    private static List<Integer> winning(String[] cells, String mark) {
        for (int[] l : LINES)
            if (cells[l[0]].equals(mark) && cells[l[1]].equals(mark) && cells[l[2]].equals(mark))
                return List.of(l[0] + 1, l[1] + 1, l[2] + 1);
        return List.of();
    }
}
