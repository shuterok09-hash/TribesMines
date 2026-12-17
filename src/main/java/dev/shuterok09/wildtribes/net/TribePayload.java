package dev.shuterok09.wildtribes.net;

import com.mojang.serialization.Codec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import io.netty.buffer.ByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;
import dev.shuterok09.wildtribes.WildTribes;

public record TribePayload(String kind, String data) implements CustomPacketPayload {
    public static final Type<TribePayload> TYPE = new Type<>(
            Identifier.fromNamespaceAndPath(WildTribes.MOD_ID, "tribe_data")
    );

    public static final StreamCodec<ByteBuf, TribePayload> STREAM_CODEC = StreamCodec.composite(
            ByteBufCodecs.STRING_UTF8, TribePayload::kind,
            ByteBufCodecs.STRING_UTF8, TribePayload::data,
            TribePayload::new
    );

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
