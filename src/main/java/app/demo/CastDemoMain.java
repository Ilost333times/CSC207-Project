package app.demo;

import app.ClientAppBuilder;
import app.ServerAppBuilder;
import networking.server.GameServer;

import javax.swing.JFrame;
import javax.swing.SwingUtilities;
import java.awt.event.WindowAdapter;
import java.awt.event.WindowEvent;
import java.net.URI;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/** Runs a prepared cast scenario with two real clients and one local server. */
public final class CastDemoMain {
    private CastDemoMain() { }

    public static void main(String[] args) throws InterruptedException {
        ServerAppBuilder builder = new ServerAppBuilder();
        builder.addMatch("MAIN", CastDemoGame.create());
        GameServer server = builder.build(0);
        server.start();
        if (!server.awaitStarted(5, TimeUnit.SECONDS)) {
            server.stop(1000);
            throw new IllegalStateException("The demo server did not start.");
        }
        URI address = URI.create("ws://localhost:" + server.getPort());
        AtomicInteger windows = new AtomicInteger(2);
        SwingUtilities.invokeLater(() -> {
            for (int index = 0; index < 2; index++) {
                JFrame frame = new ClientAppBuilder().showWindow(address, "MAIN");
                frame.addWindowListener(new WindowAdapter() {
                    @Override public void windowClosed(WindowEvent event) {
                        if (windows.decrementAndGet() == 0) {
                            new Thread(() -> {
                                try {
                                    server.stop(1000);
                                } catch (InterruptedException exception) {
                                    Thread.currentThread().interrupt();
                                }
                            }, "cast-demo-shutdown").start();
                        }
                    }
                });
            }
        });
    }
}
