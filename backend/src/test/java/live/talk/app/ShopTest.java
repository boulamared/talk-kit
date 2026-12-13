package live.talk.app;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.UUID;
import live.talk.app.a2ui.A2uiSchema;
import live.talk.app.a2ui.Cards;
import live.talk.app.core.Pending;
import live.talk.app.core.RuleException;
import live.talk.app.services.PartnerDesk;
import live.talk.app.services.PendingActions;
import live.talk.app.services.Shop;
import live.talk.app.services.ShopDesk;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;

@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT,
        properties = {"spring.datasource.url=jdbc:sqlite:target/test-shop.db", "app.agent.enabled=false"})
class ShopTest {
    @Autowired Shop shop;
    @Autowired ShopDesk desk;
    @Autowired PendingActions pending;
    @Autowired Cards cards;
    @Autowired A2uiSchema schema;

    String me = UUID.randomUUID().toString();

    @BeforeEach
    void clean() {
        shop.clearAll();
    }

    @Test
    void theCartIsCountedByTheAppAndNothingIsPaidBeforeTheYes() {
        shop.add(me, "lion-tee", 1);
        shop.add(me, "lion-tee", 1);
        Shop.Cart cart = shop.add(me, "sticker-pack", 1);
        assertThat(cart.count()).isEqualTo(3);
        assertThat(cart.total()).isEqualTo(65);
        assertThat(shop.set(me, "lion-tee", 9).lines().get(0).qty()).isEqualTo(Shop.MAX_QTY);
        shop.set(me, "lion-tee", 1);
        Pending.Order order = shop.propose(me);
        assertThat(order.total()).isEqualTo(35);
        assertThat(order.summary()).isEqualTo("1 × Mascot T-shirt, 1 × Sticker pack");
        assertThat(shop.balance(me)).isEqualTo(Shop.CREDITS);
        assertThatThrownBy(() -> shop.add(me, "<script>", 1)).isInstanceOf(RuleException.class);
    }

    @Test
    void onlyWhatTheCreditsCoverCanBeProposed() {
        assertThatThrownBy(() -> shop.propose(me)).hasMessageContaining("empty");
        shop.set(me, "velocity-hoodie", 3);
        assertThatThrownBy(() -> shop.propose(me)).hasMessageContaining("135 credits and you have 100");
    }

    @Test
    void theShopAgentTakesTheOrderOverA2aAndTracksIt() {
        shop.set(me, "standup-mug", 2);
        PendingActions.Offer offer = pending.offer(me, shop.propose(me));
        // the confirm card says what will be paid
        assertThat(schema.problemsToRenderer(cards.confirm("confirm-12345678", offer).create())).isEmpty();
        PendingActions.Outcome outcome = pending.confirmWith(me, offer.id());
        PartnerDesk.Exchange exchange = outcome.exchange();
        assertThat(exchange.state()).isEqualTo("completed");
        assertThat(exchange.wire()).isNotEmpty();
        String id = ShopDesk.orderId(exchange);
        assertThat(id).matches("ORD-[A-Z0-9]{6}");
        assertThat(shop.balance(me)).isEqualTo(70);
        assertThat(shop.cart(me).lines()).isEmpty();
        Shop.Order order = shop.order(me, id);
        assertThat(order.status()).isEqualTo("Paid with demo credits");
        assertThat(order.steps()).extracting(Shop.Step::label).contains("Shipped", "Delivered");
        // a second yes does nothing: the offer was single use
        assertThatThrownBy(() -> pending.confirmWith(me, offer.id())).isInstanceOf(RuleException.class);

        PartnerDesk.Exchange tracked = desk.track(me, id);
        assertThat(tracked.state()).isEqualTo("completed");
        assertThat(tracked.receipt().get("status")).isEqualTo("Paid with demo credits");
        // another phone cannot follow this order
        assertThatThrownBy(() -> desk.track(UUID.randomUUID().toString(), id)).hasMessageContaining("No order");

        for (var card : java.util.List.of(cards.store("store-12345678", shop.catalogue(), shop.cart(me)),
                cards.cart("cart-12345678", shop.add(me, "sprint-cap", 1)), cards.ordered("confirm-12345678", exchange, order, 70),
                cards.tracking("track-12345678", tracked, shop.order(me, id)), cards.orders("orders-12345678", shop.orders(me), 70)))
            assertThat(schema.problemsToRenderer(card.create())).as(card.id()).isEmpty();
    }

    @Test
    void theShopAgentChecksThePricesItselfAndRefusesWhatTheCreditsDoNotCover() {
        assertThatThrownBy(() -> desk.order(me, new Pending.Order(java.util.List.of(new Pending.Order.Item("lion-tee", 1)), 1, "cheap")))
                .hasMessageContaining("prices changed");
        assertThatThrownBy(() -> desk.order(me, new Pending.Order(java.util.List.of(new Pending.Order.Item("velocity-hoodie", 3)), 135, "too much")))
                .hasMessageContaining("you have 100");
        assertThat(shop.orders(me)).isEmpty();
    }
}
