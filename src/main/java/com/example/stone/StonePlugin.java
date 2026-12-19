package com.example.stone;

import com.github.retrooper.packetevents.PacketEvents;
import com.github.retrooper.packetevents.event.PacketListenerAbstract;
import com.github.retrooper.packetevents.event.PacketListenerPriority;
import com.github.retrooper.packetevents.event.PacketSendEvent;
import com.github.retrooper.packetevents.protocol.packettype.PacketType;
import com.github.retrooper.packetevents.protocol.player.ClientVersion;
import com.github.retrooper.packetevents.protocol.player.User;
import com.github.retrooper.packetevents.protocol.world.chunk.BaseChunk;
import com.github.retrooper.packetevents.protocol.world.chunk.Column;
import com.github.retrooper.packetevents.protocol.world.states.WrappedBlockState;
import com.github.retrooper.packetevents.protocol.world.states.type.StateTypes;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerBlockChange;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerChunkData;
import com.github.retrooper.packetevents.wrapper.play.server.WrapperPlayServerMultiBlockChange;
import org.bukkit.Bukkit;
import org.bukkit.Chunk;
import org.bukkit.World;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabExecutor;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

public class StonePlugin extends JavaPlugin implements TabExecutor {

    private volatile boolean stoneOn = false;
    private int stoneId;

    @Override
    public void onEnable() {
        stoneId = StateTypes.STONE.createBlockState().getGlobalId();
        getCommand("stone").setExecutor(this);
        getCommand("stone").setTabCompleter(this);
        PacketEvents.getAPI().getEventManager().registerListener(new StoneListener());
    }

    // ------------------------------------------------------------ command

    @Override
    public boolean onCommand(CommandSender sender, Command cmd, String label, String[] args) {
        if (args.length != 1 || !(args[0].equalsIgnoreCase("on") || args[0].equalsIgnoreCase("off"))) {
            sender.sendMessage("Usage: /stone <on/off>");
            return true;
        }
        stoneOn = args[0].equalsIgnoreCase("on");
        sender.sendMessage("Stone vision is now " + (stoneOn ? "ON" : "OFF"));
        refreshNonOps();
        return true;
    }

    @Override
    public List<String> onTabComplete(CommandSender sender, Command cmd, String alias, String[] args) {
        return args.length == 1 ? List.of("on", "off") : List.of();
    }

    /** Re-sends the chunks around every non-op player so the change shows immediately. */
    @SuppressWarnings("deprecation")
    private void refreshNonOps() {
        Set<Chunk> toRefresh = new HashSet<>();
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (p.isOp()) continue;
            World w = p.getWorld();
            int view = Math.min(p.getClientViewDistance(), Bukkit.getViewDistance());
            int cx = p.getLocation().getBlockX() >> 4;
            int cz = p.getLocation().getBlockZ() >> 4;
            for (int x = cx - view; x <= cx + view; x++) {
                for (int z = cz - view; z <= cz + view; z++) {
                    if (w.isChunkLoaded(x, z)) toRefresh.add(w.getChunkAt(x, z));
                }
            }
        }
        // World#refreshChunk is deprecated and may be removed, so call it by reflection.
        // If it is gone, players just see the change after their chunks reload (rejoin).
        java.lang.reflect.Method refresh = null;
        try {
            refresh = World.class.getMethod("refreshChunk", int.class, int.class);
        } catch (NoSuchMethodException e) {
            getLogger().warning("World#refreshChunk is unavailable; non-ops must rejoin to see the change.");
        }
        if (refresh == null) return;
        for (Chunk c : toRefresh) {
            try {
                refresh.invoke(c.getWorld(), c.getX(), c.getZ());
            } catch (ReflectiveOperationException ignored) {
            }
        }
    }

    // ------------------------------------------------------------ packets

    private boolean shouldHide(User user) {
        if (!stoneOn || user == null) return false;
        return !Bukkit.getOfflinePlayer(user.getUUID()).isOp();
    }

    private boolean isAir(int globalId) {
        return WrappedBlockState.getByGlobalId(globalId).getType().isAir();
    }

    private class StoneListener extends PacketListenerAbstract {
        StoneListener() {
            super(PacketListenerPriority.NORMAL);
        }

        @Override
        public void onPacketSend(PacketSendEvent event) {
            if (!stoneOn) return;
            User user = event.getUser();

            if (event.getPacketType() == PacketType.Play.Server.CHUNK_DATA) {
                if (!shouldHide(user)) return;
                ClientVersion cv = user.getClientVersion();
                WrapperPlayServerChunkData wrapper = new WrapperPlayServerChunkData(event);
                Column column = wrapper.getColumn();
                for (BaseChunk section : column.getChunks()) {
                    if (section == null || section.isEmpty()) continue;
                    for (int x = 0; x < 16; x++) {
                        for (int y = 0; y < 16; y++) {
                            for (int z = 0; z < 16; z++) {
                                int id = section.getBlockId(x, y, z);
                                if (!isAir(id)) section.set(cv, x, y, z, stoneId);
                            }
                        }
                    }
                }
                wrapper.setColumn(column);
                event.markForReEncode(true);

            } else if (event.getPacketType() == PacketType.Play.Server.BLOCK_CHANGE) {
                if (!shouldHide(user)) return;
                WrapperPlayServerBlockChange w = new WrapperPlayServerBlockChange(event);
                if (!isAir(w.getBlockId())) {
                    w.setBlockState(StateTypes.STONE.createBlockState());
                    event.markForReEncode(true);
                }

            } else if (event.getPacketType() == PacketType.Play.Server.MULTI_BLOCK_CHANGE) {
                if (!shouldHide(user)) return;
                WrapperPlayServerMultiBlockChange w = new WrapperPlayServerMultiBlockChange(event);
                for (WrapperPlayServerMultiBlockChange.EncodedBlock b : w.getBlocks()) {
                    if (!isAir(b.getBlockId())) b.setBlockId(stoneId);
                }
                event.markForReEncode(true);
            }
        }
    }
}
