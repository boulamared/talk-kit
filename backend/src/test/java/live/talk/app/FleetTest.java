package live.talk.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;
import live.talk.app.agent.AgentTools;
import live.talk.app.agent.Fleet;
import live.talk.app.services.Usage;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;

/** The fleet screen's numbers: one agent per phone, what each is doing, and nothing that identifies a person. */
@SpringBootTest(properties = {"spring.datasource.url=jdbc:sqlite:target/test-fleet.db", "app.agent.enabled=false",
        "app.screens.ai=false"})
class FleetTest {
    @Autowired Fleet fleet;

    @BeforeEach
    void clean() {
        fleet.clear();
    }

    private static AgentTools.Trail trail(String phase, String kind, String name, String service) {
        return new AgentTools.Trail(phase, kind, name, service, null, null, null, null);
    }

    @Test
    void anAgentWakesWhenItsPhoneWritesAndShowsEachStepOfItsTurn() {
        String phone = UUID.randomUUID().toString();
        assertThat(fleet.view().agents()).isEmpty();
        fleet.start(phone);
        assertThat(fleet.view().agents().get(0).status()).isEqualTo("queued");
        fleet.step(phone, trail("start", "guard", "guard", null));
        assertThat(fleet.view().agents().get(0).status()).isEqualTo("guard");
        fleet.step(phone, trail("start", "model", "model", "Front agent"));
        assertThat(fleet.view().agents().get(0).status()).isEqualTo("thinking");
        fleet.step(phone, trail("start", "tool", "list_invoices", "Invoices · MCP"));
        Fleet.View during = fleet.view();
        assertThat(during.agents().get(0).status()).isEqualTo("tool");
        assertThat(during.agents().get(0).doing()).isEqualTo("Invoices · MCP");
        assertThat(during.totals().working()).isEqualTo(1);
        fleet.step(phone, trail("end", "tool", "list_invoices", "Invoices · MCP"));
        fleet.end(phone, Usage.Outcome.ANSWERED);
        Fleet.View after = fleet.view();
        assertThat(after.agents().get(0).status()).isEqualTo("idle");
        assertThat(after.totals().working()).isZero();
        assertThat(after.totals().awake()).isEqualTo(1);
        assertThat(after.totals().toolCalls()).isEqualTo(1);
        assertThat(after.services()).extracting(Fleet.Line::label).containsExactly("Invoices · MCP");
        // an agent is named by the order it woke up: nothing of the phone is kept
        assertThat(after.agents().get(0).name()).isEqualTo("Agent 01");
    }

    @Test
    void theGuardStopAndTheWorkingAgentsComeFirst() {
        String a = UUID.randomUUID().toString(), b = UUID.randomUUID().toString(), c = UUID.randomUUID().toString();
        fleet.start(a);
        fleet.end(a, Usage.Outcome.ANSWERED);
        fleet.start(b);
        fleet.end(b, Usage.Outcome.BLOCKED);
        fleet.start(c);
        fleet.step(c, trail("start", "model", "model", null));
        Fleet.View v = fleet.view();
        assertThat(v.agents()).extracting(Fleet.Agent::status).containsExactly("thinking", "stopped", "idle");
        assertThat(v.totals()).extracting(Fleet.Totals::awake, Fleet.Totals::working, Fleet.Totals::stopped, Fleet.Totals::idle,
                Fleet.Totals::blocked).containsExactly(3, 1, 1, 1, 1);
        fleet.clear();
        assertThat(fleet.view().totals().awake()).isZero();
    }

    @Test
    void anAgentShowsItsOwnerTheStepsOfItsOwnTurnsAndNoOneElses() {
        String mine = UUID.randomUUID().toString(), other = UUID.randomUUID().toString();
        assertThat(fleet.mine(mine).name()).isNull();
        fleet.start(mine);
        fleet.start(other);
        fleet.step(mine, new AgentTools.Trail("end", "guard", "front guard", null, null, "passed", true, 40L));
        fleet.step(mine, new AgentTools.Trail("end", "tool", "list_invoices", "Invoices · MCP", "{}", "3 invoices", true, 12L));
        fleet.end(mine, Usage.Outcome.ANSWERED);
        Fleet.Mine view = fleet.mine(mine);
        assertThat(view.name()).isEqualTo("Agent 01");
        assertThat(view.turns()).isEqualTo(1);
        assertThat(view.toolCalls()).isEqualTo(1);
        assertThat(view.steps()).extracting(Fleet.Step::kind).containsExactly("guard", "tool");
        assertThat(view.tools()).extracting(Fleet.Line::label).containsExactly("Invoices · MCP");
        assertThat(fleet.mine(other).steps()).isEmpty();
        for (int i = 0; i < 30; i++) fleet.step(mine, new AgentTools.Trail("end", "tool", "t" + i, null, null, null, true, 1L));
        assertThat(fleet.mine(mine).steps()).hasSize(Fleet.MAX_STEPS);
    }
}
