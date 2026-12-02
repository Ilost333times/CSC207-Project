package app;

import app.demo.CastDemoGame;
import entity.Game;
import networking.server.GameServer;
import usecase.startgame.StartGameInteractor;
import usecase.startgame.StartGameOutputBoundary;

import java.util.Arrays;

public class ServerMain {
    public static void main(String[] args) {
        int port = Arrays.stream(args).filter(arg -> arg.startsWith("--port="))
                .mapToInt(arg -> Integer.parseInt(arg.substring(7))).findFirst().orElse(8080);
        ServerAppBuilder builder = new ServerAppBuilder();
        if (Arrays.asList(args).contains("--cast-demo")) {
            builder.addMatch("MAIN", CastDemoGame.create());
        } else {
            new StartGameInteractor(new StartGameOutputBoundary() {
                @Override public void presentGameStarted(Game game) { builder.addMatch("MAIN", game); }
                @Override public void presentStartFailure(String reason) {
                    throw new IllegalStateException(reason);
                }
            }).startGame("Player 1", "Player 2");
        }
        GameServer server = builder.build(port);
        server.start();
        Runtime.getRuntime().addShutdownHook(new Thread(() -> {
            try { server.stop(1000); }
            catch (InterruptedException exception) { Thread.currentThread().interrupt(); }
        }));
        System.out.println("Match code: MAIN. Connect two clients to port " + port + ".");
    }
}
