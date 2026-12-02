package networking.server;

import networking.protocol.MessageCodec;
import networking.protocol.MessageType;
import usecase.castspell.CastOutputBoundary;
import usecase.castspell.CastOutputData;

import java.util.function.Consumer;

public class CastNetworkOutput implements CastOutputBoundary {
    private final MessageCodec codec = new MessageCodec();
    private final Consumer<String> sendMessage;

    public CastNetworkOutput(Consumer<String> sendMessage) {
        this.sendMessage = sendMessage;
    }

    @Override
    public void sendCastToOpponent(CastOutputData outputData) {
        String message = codec.encode(
                MessageType.CAST_SPELL,
                outputData
        );

        sendMessage.accept(message);
    }
}
