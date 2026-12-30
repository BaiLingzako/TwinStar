package mod.@PACKAGE@;

import dev.twinstar.api.BytesChannel;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;

public final class Example implements ClientModInitializer {
    private static BytesChannel channel;

    @Override
    public void onInitializeClient() {
        channel = BytesChannel.register(Identifier.parse("@ID@:hello"), 64, (bytes, context) -> {
            if (bytes.length == 2 && bytes[0] == 3) {
                System.out.println("@ID@ confirmed item stack " + Byte.toUnsignedInt(bytes[1]));
            }
        });
        var id = Identifier.parse("@ID@:token");
        UseItemCallback.EVENT.register((player, level, hand) -> {
            if (hand == InteractionHand.MAIN_HAND && level.isClientSide()
                    && id.equals(BuiltInRegistries.ITEM.getKey(player.getMainHandItem().getItem()))
                    && channel.send(new byte[]{2})) return InteractionResult.SUCCESS;
            return InteractionResult.PASS;
        });
    }
}
