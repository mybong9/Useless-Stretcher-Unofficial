package com.sorrowmist.useless.stretcher.content.entity;

import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.effect.MobEffectInstance;
import net.minecraft.world.effect.MobEffects;
import net.minecraft.world.entity.player.Player;

import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.Map;

/** Applies the staff's short player boost without overwriting the player's own effects permanently. */
public final class PlayerAccelerationManager {
    public static final int DURATION_TICKS = 600;
    // A UUID survives respawn and switching single-player saves, an effect snapshot must not.
    private static final Map<MinecraftServer, Map<ServerPlayer, Active>> ACTIVE = new IdentityHashMap<>();

    private PlayerAccelerationManager() { }

    public static void apply(ServerPlayer player, int speed) {
        if (speed <= 0) {
            clear(player);
            return;
        }
        int amplifier = Math.max(0, Integer.numberOfTrailingZeros(Integer.highestOneBit(speed)) - 1);
        Map<ServerPlayer, Active> players = ACTIVE.computeIfAbsent(player.serverLevel().getServer(),
                ignored -> new IdentityHashMap<>());
        Active old = players.remove(player);
        if (old != null) restore(player, old);
        MobEffectInstance previousSpeed = copy(player, MobEffects.MOVEMENT_SPEED);
        MobEffectInstance previousHaste = copy(player, MobEffects.DIG_SPEED);
        player.addEffect(new MobEffectInstance(MobEffects.MOVEMENT_SPEED, DURATION_TICKS, amplifier,
                false, true, true));
        player.addEffect(new MobEffectInstance(MobEffects.DIG_SPEED, DURATION_TICKS, amplifier,
                false, true, true));
        players.put(player, new Active(DURATION_TICKS, amplifier, previousSpeed, previousHaste,
                player.getEffect(MobEffects.MOVEMENT_SPEED), player.getEffect(MobEffects.DIG_SPEED)));
    }

    public static void tick(MinecraftServer server) {
        var players = ACTIVE.get(server);
        if (players == null || players.isEmpty()) return;
        Iterator<Map.Entry<ServerPlayer, Active>> iterator = players.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            ServerPlayer player = entry.getKey();
            if (!player.isAlive() || server.getPlayerList().getPlayer(player.getUUID()) != player) {
                iterator.remove();
                continue;
            }
            if (TimeStopManager.isPaused(player.serverLevel()) && !TimeStopManager.mayPlayerTickDuringPause(player)) continue;
            Active active = entry.getValue().decrement();
            if (active.remaining() <= 0) {
                iterator.remove();
                restore(player, active);
            } else {
                entry.setValue(active);
            }
        }
    }

    public static void clear(Player player) {
        Active active = remove(player);
        if (active != null && player.isAlive()) restore(player, active);
    }

    public static void forget(Player player) {
        remove(player);
    }

    private static Active remove(Player player) {
        if (!(player instanceof ServerPlayer online)) return null;
        var players = ACTIVE.get(online.serverLevel().getServer());
        return players == null ? null : players.remove(online);
    }

    public static void stop(MinecraftServer server) {
        ACTIVE.remove(server);
    }

    private static MobEffectInstance copy(Player player, net.minecraft.world.effect.MobEffect effect) {
        MobEffectInstance value = player.getEffect(effect);
        return value == null ? null : new MobEffectInstance(value);
    }

    private static void restore(Player player, Active active) {
        restoreEffect(player, MobEffects.MOVEMENT_SPEED, active.amplifier(), active.speed(), active.previousSpeed());
        restoreEffect(player, MobEffects.DIG_SPEED, active.amplifier(), active.haste(), active.previousHaste());
    }

    private static void restoreEffect(Player player, net.minecraft.world.effect.MobEffect effect, int amplifier,
                                      MobEffectInstance applied, MobEffectInstance previous) {
        MobEffectInstance current = player.getEffect(effect);
        if (current != null) {
            if (current != applied || current.getAmplifier() != amplifier
                    || current.isInfiniteDuration() || current.getDuration() > DURATION_TICKS) return;
            player.removeEffect(effect);
        }
        if (previous != null) player.addEffect(new MobEffectInstance(previous));
    }

    private record Active(int remaining, int amplifier, MobEffectInstance previousSpeed,
                          MobEffectInstance previousHaste, MobEffectInstance speed, MobEffectInstance haste) {
        private Active decrement() {
            return new Active(remaining - 1, amplifier, previousSpeed, previousHaste, speed, haste);
        }
    }
}
