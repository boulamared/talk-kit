package live.talk.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.fasterxml.jackson.databind.ObjectMapper;
import live.talk.app.a2ui.A2uiSchema;
import live.talk.app.a2ui.Cards;
import live.talk.app.agent.AgentTools;
import live.talk.app.agent.GamePlayer;
import live.talk.app.core.RuleException;
import live.talk.app.services.GameService;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/** Tic-tac-toe: the model only picks a cell; turns, taken cells and the result are decided in code. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = {"spring.datasource.url=jdbc:sqlite:target/test-game.db", "app.agent.enabled=false"})
class GameTest {
    @Autowired GameService games;
    @Autowired GamePlayer player;
    @Autowired Cards cards;
    @Autowired A2uiSchema schema;
    @Autowired ObjectMapper json;

    @Test
    void theCodeEnforcesTurnsCellsAndTheResult() {
        GameService.Game g = games.start("p", "French");
        assertThat(g.status()).isEqualTo(GameService.YOUR_TURN);
        String id = g.id();
        assertThatThrownBy(() -> games.answer("p", id, 5, "mine")).isInstanceOf(RuleException.class);
        g = games.play("p", id, 1);
        assertThat(g.status()).isEqualTo(GameService.AI_TURN);
        assertThatThrownBy(() -> games.play("p", id, 2)).isInstanceOf(RuleException.class);
        assertThatThrownBy(() -> games.answer("p", id, 1, "taken")).isInstanceOf(RuleException.class);
        assertThatThrownBy(() -> games.answer("p", id, 10, "off")).isInstanceOf(RuleException.class);
        games.answer("p", id, 4, "ok");
        games.play("p", id, 2);
        games.answer("p", id, 5, "ok");
        g = games.play("p", id, 3);
        assertThat(g.status()).isEqualTo(GameService.WON);
        assertThat(g.line()).containsExactly(1, 2, 3);
        assertThat(g.language()).isEqualTo("French");
        assertThatThrownBy(() -> games.play("p", id, 9)).isInstanceOf(RuleException.class);
        assertThatThrownBy(() -> games.play("p", "old-game", 9)).isInstanceOf(RuleException.class);
    }

    @Test
    void aDrawIsADraw() {
        String id = games.start("d", "English").id();
        int[][] moves = {{1, 2}, {3, 5}, {4, 6}, {8, 7}};
        for (int[] m : moves) {
            games.play("d", id, m[0]);
            games.answer("d", id, m[1], "hm");
        }
        assertThat(games.play("d", id, 9).status()).isEqualTo(GameService.DRAW);
    }

    @Test
    void aMoveOnATakenCellGoesBackToTheModel() throws Exception {
        var free = java.util.List.of(2, 3);
        assertThat(problem("{\"cell\":1,\"say\":\"hi\"}", free)).contains("not free");
        assertThat(problem("{\"cell\":\"x\",\"say\":\"hi\"}", free)).contains("number");
        assertThat(problem("{\"cell\":2,\"say\":\"\"}", free)).contains("say");
        assertThat(problem("{\"cell\":3,\"say\":\"Corner? Bold.\"}", free)).isNull();
    }

    private String problem(String move, java.util.List<Integer> free) throws Exception {
        var method = GamePlayer.class.getDeclaredMethod("problem", com.fasterxml.jackson.databind.JsonNode.class, java.util.List.class);
        method.setAccessible(true);
        return (String) method.invoke(null, json.readTree(move), free);
    }

    @Test
    void withoutAModelTheAppPicksAFreeCellAndSaysSo() {
        GameService.Game g = games.play("o", games.start("o", "English").id(), 5);
        GamePlayer.Move move = player.choose(g);
        assertThat(move.byModel()).isFalse();
        assertThat(g.free()).contains(move.cell());
    }

    @Test
    void everyBoardIsAValidA2uiCard() {
        GameService.Game g = games.start("c", "English");
        valid(cards.companion(new AgentTools.Widget("tictactoe", g)).create());
        g = games.play("c", g.id(), 5);
        g = games.answer("c", g.id(), 1, "Corner for me.");
        valid(cards.ticTacToe("tictactoe-1", g).update());
        assertThat(cards.ticTacToe("tictactoe-1", g).create().toString()).contains("\"ttt\"").contains("Corner for me.");
    }

    private void valid(Object message) {
        if (message instanceof java.util.List<?> list) list.forEach(this::valid);
        else assertThat(schema.problemsToRenderer((com.fasterxml.jackson.databind.JsonNode) message)).as(message.toString()).isEmpty();
    }
}
