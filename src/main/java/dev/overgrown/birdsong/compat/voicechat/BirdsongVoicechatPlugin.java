package dev.overgrown.birdsong.compat.voicechat;

import de.maxhenkel.voicechat.api.ForgeVoicechatPlugin;
import de.maxhenkel.voicechat.api.Position;
import de.maxhenkel.voicechat.api.ServerPlayer;
import de.maxhenkel.voicechat.api.VoicechatConnection;
import de.maxhenkel.voicechat.api.VoicechatPlugin;
import de.maxhenkel.voicechat.api.VoicechatServerApi;
import de.maxhenkel.voicechat.api.events.ClientSoundEvent;
import de.maxhenkel.voicechat.api.events.ClientVoicechatConnectionEvent;
import de.maxhenkel.voicechat.api.events.EntitySoundPacketEvent;
import de.maxhenkel.voicechat.api.events.EventRegistration;
import de.maxhenkel.voicechat.api.events.MicrophonePacketEvent;
import de.maxhenkel.voicechat.api.events.PlayerStateChangedEvent;
import de.maxhenkel.voicechat.api.events.SoundPacketEvent;
import de.maxhenkel.voicechat.api.events.VoiceDistanceEvent;
import de.maxhenkel.voicechat.api.events.VoicechatServerStartedEvent;
import de.maxhenkel.voicechat.api.events.VoicechatServerStoppedEvent;
import de.maxhenkel.voicechat.api.packets.EntitySoundPacket;
import de.maxhenkel.voicechat.api.packets.MicrophonePacket;
import dev.overgrown.birdsong.compat.SpeechAudioBus;
import dev.overgrown.birdsong.compat.VoiceMods;
import dev.overgrown.birdsong.voice.VoiceChat;
import dev.overgrown.birdsong.voice.VoiceHearing;
import dev.overgrown.birdsong.voice.VoiceState;
import org.jetbrains.annotations.Nullable;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.util.UUID;

@ForgeVoicechatPlugin
public final class BirdsongVoicechatPlugin implements VoicechatPlugin, VoiceChat {
    private static final float SAMPLE_RATE = 48000.0F;
    private static final @Nullable MethodHandle MUTED = findMuted();

    private volatile @Nullable VoicechatServerApi api;

    @Override
    public String getPluginId() {
        return "birdsong";
    }

    @Override
    public void registerEvents(EventRegistration registration) {
        registration.registerEvent(ClientSoundEvent.class, this::onClientSound);
        registration.registerEvent(ClientVoicechatConnectionEvent.class, event -> VoiceMods.setSimpleVoiceChatConnected(event.isConnected()));
        registration.registerEvent(MicrophonePacketEvent.class, this::onMicrophone);
        registration.registerEvent(PlayerStateChangedEvent.class, this::onStateChanged);
        registration.registerEvent(VoicechatServerStartedEvent.class, this::onServerStarted);
        registration.registerEvent(VoicechatServerStoppedEvent.class, this::onServerStopped);
        registration.registerEvent(VoiceDistanceEvent.class, this::onVoiceDistance);
        registration.registerEvent(EntitySoundPacketEvent.class, this::onEntitySound);
    }

    private void onServerStarted(VoicechatServerStartedEvent event) {
        api = event.getVoicechat();
        VoiceState.add(this);
    }

    private void onServerStopped(VoicechatServerStoppedEvent event) {
        VoiceState.remove(this);
        VoiceHearing.reset();
        api = null;
    }

    private static @Nullable MethodHandle findMuted() {
        try {
            return MethodHandles.publicLookup().findVirtual(VoicechatConnection.class, "isMuted", MethodType.methodType(boolean.class));
        } catch (ReflectiveOperationException e) {
            return null;
        }
    }

    private @Nullable VoicechatConnection connection(UUID player) {
        VoicechatServerApi voicechat = api;
        return voicechat == null ? null : voicechat.getConnectionOf(player);
    }

    @Override
    public boolean isOffline(UUID player) {
        VoicechatConnection connection = connection(player);
        return connection != null && (connection.isDisabled() || !connection.isConnected());
    }

    @Override
    public boolean isMuted(UUID player) {
        VoicechatConnection connection = MUTED == null ? null : connection(player);
        if (connection == null) return false;
        try {
            return (boolean) MUTED.invokeExact(connection);
        } catch (Throwable t) {
            return false;
        }
    }

    @Override
    public double distance(UUID player, boolean whispering) {
        VoicechatServerApi voicechat = api;
        if (voicechat == null) return -1.0;
        double whisper = whispering ? voicechat.getServerConfig().getDouble("whisper_distance", -1.0) : -1.0;
        return whisper < 0.0 ? voicechat.getVoiceChatDistance() : whisper;
    }

    private void onClientSound(ClientSoundEvent event) {
        if (!SpeechAudioBus.isListening()) return;
        short[] raw = event.getRawAudio();
        if (raw != null) SpeechAudioBus.write(this, raw, SAMPLE_RATE);
    }

    private void onMicrophone(MicrophonePacketEvent event) {
        VoicechatConnection connection = event.getSenderConnection();
        if (connection == null) return;
        ServerPlayer player = connection.getPlayer();
        if (player == null) return;
        MicrophonePacket packet = event.getPacket();
        byte[] data = packet.getOpusEncodedData();
        if (data == null || data.length == 0) {
            VoiceState.ended(player.getUuid());
        } else {
            VoiceState.micPacket(player.getUuid(), data.length, packet.isWhispering());
        }
    }

    private void onStateChanged(PlayerStateChangedEvent event) {
        if (event.isDisconnected() && event.getPlayerUuid() != null) VoiceState.ended(event.getPlayerUuid());
    }

    private void onVoiceDistance(VoiceDistanceEvent event) {
        VoicechatConnection connection = event.getSenderConnection();
        if (connection == null) return;
        ServerPlayer speaker = connection.getPlayer();
        if (speaker == null) return;
        float base = event.getDistance();
        float reach = VoiceHearing.broadcast(speaker.getUuid(), event.getPacket().isWhispering(), base);
        if (reach != base) event.setDistance(reach);
    }

    private void onEntitySound(EntitySoundPacketEvent event) {
        if (!SoundPacketEvent.SOURCE_PROXIMITY.equals(event.getSource())) return;
        VoicechatServerApi voicechat = api;
        if (voicechat == null) return;
        VoicechatConnection receiverConnection = event.getReceiverConnection();
        if (receiverConnection == null) return;
        ServerPlayer listener = receiverConnection.getPlayer();
        if (listener == null) return;
        EntitySoundPacket packet = event.getPacket();
        float sent = packet.getDistance();
        float effective = (float) VoiceHearing.heard(listener.getUuid(), packet.getEntityUuid(), packet.isWhispering(), sent);
        if (effective <= 0.0F) {
            event.cancel();
            return;
        }
        if (effective == sent) return;
        VoicechatConnection senderConnection = event.getSenderConnection();
        ServerPlayer speaker = senderConnection == null ? null : senderConnection.getPlayer();
        if (speaker == null) return;
        event.cancel();
        if (distanceSquared(listener.getPosition(), speaker.getPosition()) > effective * effective) return;
        voicechat.sendEntitySoundPacketTo(receiverConnection, packet.entitySoundPacketBuilder().distance(effective).build());
    }

    private static double distanceSquared(Position a, Position b) {
        double dx = a.getX() - b.getX();
        double dy = a.getY() - b.getY();
        double dz = a.getZ() - b.getZ();
        return dx * dx + dy * dy + dz * dz;
    }
}
