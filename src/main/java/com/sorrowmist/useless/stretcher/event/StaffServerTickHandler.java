package com.sorrowmist.useless.stretcher.event;

import com.sorrowmist.useless.stretcher.UselessStretcherMod;

import com.sorrowmist.useless.stretcher.content.entity.PlayerAccelerationManager;
import com.sorrowmist.useless.stretcher.content.entity.TimeStopManager;
import net.minecraftforge.eventbus.api.SubscribeEvent;
import net.minecraftforge.eventbus.api.EventPriority;
import net.minecraftforge.event.entity.player.PlayerEvent;
import net.minecraftforge.event.server.ServerStoppingEvent;
import net.minecraftforge.fml.common.Mod.EventBusSubscriber;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.event.TickEvent.ServerTickEvent;

@EventBusSubscriber(modid = UselessStretcherMod.MODID)
public final class StaffServerTickHandler {
    private StaffServerTickHandler() { }

    // Finish the stop only after the per-dimension acceleration pass observed this tick.
    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void tick(ServerTickEvent event) {
        if (event.phase != net.minecraftforge.event.TickEvent.Phase.END) return;
        com.sorrowmist.useless.stretcher.content.entity.StaffPhaseManager.tick(event.getServer());
        PlayerAccelerationManager.tick(event.getServer());
        TimeStopManager.tick(event.getServer());
    }

    @SubscribeEvent
    public static void logout(PlayerEvent.PlayerLoggedOutEvent event) {
        PlayerAccelerationManager.clear(event.getEntity());
    }

    @SubscribeEvent
    public static void clone(PlayerEvent.Clone event) {
        PlayerAccelerationManager.forget(event.getOriginal());
    }

    @SubscribeEvent
    public static void stopping(ServerStoppingEvent event) {
        for (var player : event.getServer().getPlayerList().getPlayers()) PlayerAccelerationManager.clear(player);
    }

    @SubscribeEvent
    public static void stop(ServerStoppedEvent event) {
        com.sorrowmist.useless.stretcher.content.entity.StaffPhaseManager.clear();
        PlayerAccelerationManager.stop(event.getServer());
    }
}
