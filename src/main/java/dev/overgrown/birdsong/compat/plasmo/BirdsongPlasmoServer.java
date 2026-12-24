package dev.overgrown.birdsong.compat.plasmo;

import dev.overgrown.birdsong.voice.VoiceChat;
import dev.overgrown.birdsong.voice.VoiceHearing;
import dev.overgrown.birdsong.voice.VoiceState;
import org.jetbrains.annotations.Nullable;
import su.plo.slib.api.server.position.ServerPos3d;
import su.plo.voice.api.addon.AddonInitializer;
import su.plo.voice.api.addon.InjectPlasmoVoice;
import su.plo.voice.api.addon.annotation.Addon;
import su.plo.voice.api.event.EventPriority;
import su.plo.voice.api.event.EventSubscribe;
import su.plo.voice.api.server.PlasmoVoiceServer;
import su.plo.voice.api.server.audio.capture.PlayerActivationInfo;
import su.plo.voice.api.server.audio.capture.ServerActivation;
import su.plo.voice.api.server.audio.source.ServerPlayerSource;
import su.plo.voice.api.server.config.ServerConfig;
import su.plo.voice.api.server.event.audio.source.PlayerSpeakEndEvent;
import su.plo.voice.api.server.event.audio.source.PlayerSpeakEvent;
import su.plo.voice.api.server.event.audio.source.ServerSourceAudioPacketEvent;
import su.plo.voice.api.server.event.audio.source.ServerSourcePacketEvent;
import su.plo.voice.api.server.player.VoicePlayer;
import su.plo.voice.api.server.player.VoiceServerPlayer;
import su.plo.voice.api.server.socket.UdpServerConnection;
import su.plo.voice.proto.data.audio.capture.VoiceActivation;
import su.plo.voice.proto.packets.udp.clientbound.SourceAudioPacket;
import su.plo.voice.proto.packets.udp.serverbound.PlayerAudioPacket;

import java.util.UUID;

@Addon(id = "birdsong", name = "Birdsong", version = "1", authors = "Overgrown")
public final class BirdsongPlasmoServer implements AddonInitializer, VoiceChat {
    private static final UUID WHISPER_ID = VoiceActivation.generateId("whisper");
    private static final double WHISPER_SHARE = 0.5;
    private static final int ENCRYPTION_BYTES = 24;
    private static final int FRAME_HEADER_BITRATE = 3_000;
    private static final int REFERENCE_BITRATE = 51_000;

    @InjectPlasmoVoice
    private PlasmoVoiceServer voice;

    private BirdsongPlasmoServer() {}

    public static void load() {
        PlasmoVoiceServer.getAddonsLoader().load(new BirdsongPlasmoServer());
    }

    @Override
    public void onAddonInitialize() {
        VoiceState.add(this);
    }

    @Override
    public void onAddonShutdown() {
        VoiceState.remove(this);
        VoiceHearing.reset();
    }

    @Override
    public boolean isOffline(UUID player) {
        VoicePlayer known = find(player);
        return known != null && (!known.hasVoiceChat() || known.isVoiceDisabled());
    }

    @Override
    public boolean isMuted(UUID player) {
        VoicePlayer known = find(player);
        return known != null && (known.isMicrophoneMuted() || voice.getMuteManager().getMute(player).isPresent());
    }

    @Override
    public double distance(UUID player, boolean whispering) {
        VoicePlayer known = find(player);
        int distance = known == null ? -1 : known.getActivationDistanceById(VoiceActivation.PROXIMITY_ID);
        if (distance <= 0) {
            distance = voice.getActivationManager().getActivationById(VoiceActivation.PROXIMITY_ID)
                .map(ServerActivation::getDefaultDistance).orElse(-1);
        }
        return whispering ? distance * WHISPER_SHARE : distance;
    }

    private @Nullable VoicePlayer find(UUID player) {
        return voice.getPlayerManager().getPlayerById(player).orElse(null);
    }

    @EventSubscribe(priority = EventPriority.LOWEST)
    public void onSpeak(PlayerSpeakEvent event) {
        PlayerAudioPacket packet = event.getPacket();
        VoiceState.micPacket(event.getPlayer().getInstance().getUuid(), comparableSize(packet.getData().length),
            WHISPER_ID.equals(packet.getActivationId()));
    }

    @EventSubscribe(priority = EventPriority.LOWEST)
    public void onSpeakEnd(PlayerSpeakEndEvent event) {
        VoiceState.ended(event.getPlayer().getInstance().getUuid());
    }

    private int comparableSize(int encryptedBytes) {
        ServerConfig.Voice settings = voice.getConfig().voice();
        int bitrate = settings.opus().bitrate();
        int target = bitrate > 0 ? bitrate : FRAME_HEADER_BITRATE + settings.sampleRate();
        return (int) ((long) Math.max(0, encryptedBytes - ENCRYPTION_BYTES) * REFERENCE_BITRATE / target);
    }

    @EventSubscribe(priority = EventPriority.HIGHEST)
    public void onSourceAudio(ServerSourceAudioPacketEvent event) {
        if (!(event.getSource() instanceof ServerPlayerSource source)
            || event.getResult() == ServerSourceAudioPacketEvent.Result.HANDLED) return;
        UUID speaker = source.getPlayer().getInstance().getUuid();
        PlayerActivationInfo activation = event.getActivationInfo();
        boolean whispering = activation != null && WHISPER_ID.equals(activation.getAudioPacket().getActivationId());
        SourceAudioPacket packet = event.getPacket();
        short sent = packet.getDistance();
        short reach = blocks(VoiceHearing.broadcast(speaker, whispering, sent));
        if (VoiceHearing.isSameForAll(speaker)) {
            if (reach == sent) return;
            if (reach == 0) {
                event.setResult(ServerSourceAudioPacketEvent.Result.HANDLED);
                return;
            }
            packet.setDistance(reach);
            event.setDistance(reach);
            return;
        }
        event.setResult(ServerSourceAudioPacketEvent.Result.HANDLED);
        if (reach > 0) sendToEach(source, speaker, whispering, packet);
    }

    private void sendToEach(ServerPlayerSource source, UUID speaker, boolean whispering, SourceAudioPacket packet) {
        ServerPos3d from = source.getPosition();
        ServerPos3d to = new ServerPos3d();
        byte state = (byte) source.getState();
        for (UdpServerConnection connection : voice.getUdpConnectionManager().getConnections()) {
            VoiceServerPlayer listener = connection.getPlayer();
            if (!source.matchFilters(listener)) continue;
            short range = blocks(VoiceHearing.heard(listener.getInstance().getUuid(), speaker, whispering, packet.getDistance()));
            if (range == 0) continue;
            listener.getInstance().getServerPosition(to);
            if (!from.getWorld().equals(to.getWorld()) || from.distanceSquared(to) > (double) range * range) continue;
            connection.sendPacket(new SourceAudioPacket(packet.getSequenceNumber(), state, packet.getData(), packet.getSourceId(), range));
        }
    }

    @EventSubscribe(priority = EventPriority.HIGHEST)
    public void onSourcePacket(ServerSourcePacketEvent event) {
        if (!(event.getSource() instanceof ServerPlayerSource source)) return;
        UUID speaker = source.getPlayer().getInstance().getUuid();
        short sent = event.getDistance();
        short reach = blocks(Math.max(VoiceHearing.widest(speaker, false, sent), VoiceHearing.widest(speaker, true, sent)));
        if (reach > sent) event.setDistance(reach);
    }

    private static short blocks(double distance) {
        return distance <= 0.0 ? 0 : (short) Math.min(Short.MAX_VALUE, Math.max(1L, Math.round(distance)));
    }
}
