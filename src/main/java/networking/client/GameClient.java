package networking.client;

import networking.MessageRouter;
import networking.protocol.Message;
import networking.protocol.MessageCodec;
import org.java_websocket.client.WebSocketClient;
import org.java_websocket.handshake.ServerHandshake;

import javax.swing.*;
import java.net.URI;
import java.util.function.Consumer;

public class GameClient extends WebSocketClient {
    private final MessageCodec codec = new MessageCodec();
    private final MessageRouter<Void> router;
    private Runnable connected = () -> { };
    private Consumer<String> unavailable = message -> { };

    public GameClient(URI serverUri, MessageRouter<Void> router) {
        super(serverUri);
        this.router = router;
    }

    public void setConnectionListeners(Runnable connected, Consumer<String> unavailable) {
        this.connected = connected;
        this.unavailable = unavailable;
    }

    @Override
    public void onOpen(ServerHandshake handshake) {
        System.out.println("Connected to server.");
        SwingUtilities.invokeLater(() -> {
            if (isOpen()) connected.run();
        });
    }

    @Override
    public void onMessage(String raw) {
        try {
            Message message = codec.decode(raw);
            SwingUtilities.invokeLater(() -> {
                if (message != null && message.type() != null && router.hasListener(message.type())) {
                    router.dispatch(null, message);
                }
            });
        } catch (RuntimeException exception) {
            SwingUtilities.invokeLater(() -> unavailable.accept("Could not read the server message."));
        }
    }

    @Override
    public void onClose(
            int code, String reason, boolean remote) {
        System.out.println("Disconnected (Goodbye World!)");
        SwingUtilities.invokeLater(() -> unavailable.accept("Disconnected. Reopen the client to reconnect."));
    }

    @Override
    public void onError(Exception ex) {
        ex.printStackTrace();
        SwingUtilities.invokeLater(() -> unavailable.accept(
                "Connection unavailable. Check the server address and reopen the client."));
    }
}
