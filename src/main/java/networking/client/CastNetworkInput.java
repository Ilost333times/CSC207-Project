package networking.client;

import adapters.controller.CastDeliveryException;
import networking.protocol.MessageCodec;
import networking.protocol.MessageType;
import usecase.castspell.CastInputBoundary;
import usecase.castspell.CastInputData;

import java.util.function.Consumer;

public class CastNetworkInput implements CastInputBoundary {
    private final MessageCodec codec = new MessageCodec();
    private final Consumer<String> sendMessage;

    public CastNetworkInput(Consumer<String> sendMessage) {
        this.sendMessage = sendMessage;
    }

    @Override
    public void execute(CastInputData inputData) {
        String message = codec.encode(
                MessageType.CAST_SPELL,
                inputData
        );

        try {
            sendMessage.accept(message);
        } catch (RuntimeException exception) {
            throw new CastDeliveryException(exception);
        }
    }
}
