package dev.baatcheet.web.realtime;

import org.springframework.beans.factory.ObjectProvider;
import org.springframework.beans.factory.annotation.Qualifier;
import org.springframework.messaging.Message;
import org.springframework.messaging.MessageChannel;
import org.springframework.messaging.MessageHandler;
import org.springframework.messaging.simp.broker.SimpleBrokerMessageHandler;
import org.springframework.messaging.simp.stomp.StompCommand;
import org.springframework.messaging.simp.stomp.StompHeaderAccessor;
import org.springframework.messaging.simp.user.UserDestinationMessageHandler;
import org.springframework.messaging.support.ExecutorChannelInterceptor;
import org.springframework.messaging.support.MessageBuilder;
import org.springframework.messaging.support.MessageHeaderAccessor;
import org.springframework.stereotype.Component;

/**
 * Answers {@code SUBSCRIBE} frames that carry a {@code receipt} header with a STOMP {@code RECEIPT}
 * once the subscription is <b>registered</b> (T3.05, parking-lot P-26). Spring's simple broker only
 * answers {@code DISCONNECT} receipts.
 *
 * <p>Why: after a reconnect the client fetches what it missed ({@code after=<last id>}). If that
 * runs before the server has registered the new subscriptions — slow under load — a message
 * committed in between reaches the client neither live nor through the gap fill. Seen in the
 * browser smoke test; with receipts the client fills the gap only after its subscriptions exist.
 *
 * <p>The receipt is sent after the handler that registers the subscription: the user-destination
 * handler for {@code /user/...}, the broker for everything else. Refused subscriptions never reach
 * them ({@link SubscriptionGuard} drops the frame), so they get no receipt.
 */
@Component
public class SubscriptionReceipts implements ExecutorChannelInterceptor {

  private final ObjectProvider<MessageChannel> clientOutbound; // lazy: built after interceptors

  public SubscriptionReceipts(
      @Qualifier("clientOutboundChannel") ObjectProvider<MessageChannel> clientOutbound) {
    this.clientOutbound = clientOutbound;
  }

  @Override
  public void afterMessageHandled(
      Message<?> message, MessageChannel channel, MessageHandler handler, Exception ex) {
    StompHeaderAccessor accessor =
        MessageHeaderAccessor.getAccessor(message, StompHeaderAccessor.class);
    if (ex != null
        || accessor == null
        || accessor.getCommand() != StompCommand.SUBSCRIBE
        || accessor.getReceipt() == null) {
      return;
    }
    String destination = accessor.getDestination();
    boolean userDestination =
        destination != null && destination.startsWith(StompDestinations.USER_PREFIX + "/");
    boolean registrar =
        userDestination
            ? handler instanceof UserDestinationMessageHandler
            : handler instanceof SimpleBrokerMessageHandler;
    if (!registrar) {
      return;
    }
    StompHeaderAccessor receipt = StompHeaderAccessor.create(StompCommand.RECEIPT);
    receipt.setReceiptId(accessor.getReceipt());
    receipt.setSessionId(accessor.getSessionId());
    clientOutbound
        .getObject()
        .send(MessageBuilder.createMessage(new byte[0], receipt.getMessageHeaders()));
  }
}
