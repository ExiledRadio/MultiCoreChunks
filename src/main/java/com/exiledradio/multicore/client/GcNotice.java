/*
 * Copyright (c) 2026 ExiledRadio
 * SPDX-License-Identifier: LGPL-2.1-only
 */

package com.exiledradio.multicore.client;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.lang.management.GarbageCollectorMXBean;
import java.lang.management.ManagementFactory;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.Properties;

import com.exiledradio.multicore.Log;
import com.exiledradio.multicore.MultiCoreConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiScreen;
import net.minecraft.command.CommandBase;
import net.minecraft.command.ICommandSender;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.text.ITextComponent;
import net.minecraft.util.text.Style;
import net.minecraft.util.text.TextComponentString;
import net.minecraft.util.text.TextFormatting;
import net.minecraft.util.text.event.ClickEvent;
import net.minecraft.util.text.event.HoverEvent;
import net.minecraftforge.client.ClientCommandHandler;
import net.minecraftforge.fml.common.eventhandler.SubscribeEvent;
import net.minecraftforge.fml.common.gameevent.TickEvent;
import net.minecraftforge.fml.relauncher.Side;
import net.minecraftforge.fml.relauncher.SideOnly;

/**
 * client.gcNotice: on Java 8 with its default (parallel) or the serial collector, the game stops for about 150 ms every
 * few seconds while flying or exploring, with or without Multi-Core (full collections as chunks come and go; measured
 * on Forge 2860 from the CurseForge app, which passes only -Xmx/-Xms). G1 removes those pauses, but a running JVM
 * cannot change its collector, so once per launch, 5 s into the first world, one chat line offers the G1 arguments
 * (copied to the clipboard by a client command, as 1.12 chat has no copy action) and a "don't show again", kept in
 * config/multicore-state.properties.
 */
@SideOnly(Side.CLIENT)
public final class GcNotice {

    static final String ARGS = "-XX:+UnlockExperimentalVMOptions -XX:+UseG1GC -XX:G1NewSizePercent=20 "
            + "-XX:G1ReservePercent=20 -XX:MaxGCPauseMillis=50 -XX:G1HeapRegionSize=32M";
    private static final String STATE = "config/multicore-state.properties";
    private static final String HIDDEN = "gcNoticeHidden";

    private boolean done;
    private int inWorldTicks;

    public static void register() {
        GcNotice n = new GcNotice();
        net.minecraftforge.common.MinecraftForge.EVENT_BUS.register(n);
        ClientCommandHandler.instance.registerCommand(new Command());
    }

    /** Java 8 with a stop-the-world collector for the old generation (parallel or serial), or null. */
    static String oldCollector() {
        if (!System.getProperty("java.specification.version", "").startsWith("1.")) {
            return null;
        }
        for (GarbageCollectorMXBean b : ManagementFactory.getGarbageCollectorMXBeans()) {
            String n = b.getName();
            if (n.equals("PS MarkSweep") || n.equals("MarkSweepCompact")) {
                return n;
            }
        }
        return null;
    }

    @SubscribeEvent
    public void tick(TickEvent.ClientTickEvent e) {
        if (done || e.phase != TickEvent.Phase.END) {
            return;
        }
        Minecraft mc = Minecraft.getMinecraft();
        if (mc.player == null || mc.world == null) {
            inWorldTicks = 0;
            return;
        }
        if (++inWorldTicks < 100) {
            return;
        }
        done = true;
        String collector = oldCollector();
        if (!MultiCoreConfig.gcNotice || collector == null || hidden()) {
            return;
        }
        Log.LOGGER.info("Multi-Core: Java 8 with {}: showing the G1 notice (client.gcNotice)", collector);
        ITextComponent msg = new TextComponentString("[Multi-Core] ").setStyle(new Style().setColor(TextFormatting.GOLD));
        msg.appendSibling(new TextComponentString("Java 8's default garbage collector pauses this game for about 0.15 s "
                + "every few seconds. Adding the G1 Java arguments to your launcher profile removes the pauses. ")
                .setStyle(new Style().setColor(TextFormatting.GRAY)));
        msg.appendSibling(link("[Copy arguments]", "/multicoregc copy", "Copies the G1 Java arguments to the clipboard"));
        msg.appendSibling(new TextComponentString(" "));
        msg.appendSibling(link("[Don't show again]", "/multicoregc hide", "Hides this message for good"));
        mc.player.sendMessage(msg);
    }

    private static ITextComponent link(String text, String command, String hover) {
        return new TextComponentString(text).setStyle(new Style().setColor(TextFormatting.AQUA).setUnderlined(true)
                .setClickEvent(new ClickEvent(ClickEvent.Action.RUN_COMMAND, command))
                .setHoverEvent(new HoverEvent(HoverEvent.Action.SHOW_TEXT, new TextComponentString(hover))));
    }

    private static Path stateFile() {
        return Paths.get(STATE);
    }

    static boolean hidden() {
        Properties p = new Properties();
        Path f = stateFile();
        if (Files.isRegularFile(f)) {
            try (InputStream in = Files.newInputStream(f)) {
                p.load(in);
            } catch (IOException ex) {
                return false;
            }
        }
        return Boolean.parseBoolean(p.getProperty(HIDDEN, "false"));
    }

    static void hide() {
        Properties p = new Properties();
        Path f = stateFile();
        try {
            if (Files.isRegularFile(f)) {
                try (InputStream in = Files.newInputStream(f)) {
                    p.load(in);
                }
            }
            p.setProperty(HIDDEN, "true");
            Files.createDirectories(f.toAbsolutePath().getParent());
            try (OutputStream out = Files.newOutputStream(f)) {
                p.store(out, "Multi-Core client state");
            }
        } catch (IOException ex) {
            Log.LOGGER.warn("Multi-Core: could not write {}", f, ex);
        }
    }

    /** /multicoregc copy|hide: the notice's buttons (client side only). */
    static final class Command extends CommandBase {

        @Override
        public String getName() {
            return "multicoregc";
        }

        @Override
        public String getUsage(ICommandSender sender) {
            return "/multicoregc <copy|hide>";
        }

        @Override
        public int getRequiredPermissionLevel() {
            return 0;
        }

        @Override
        public boolean checkPermission(MinecraftServer server, ICommandSender sender) {
            return true;
        }

        @Override
        public void execute(MinecraftServer server, ICommandSender sender, String[] args) {
            String what = args.length > 0 ? args[0] : "";
            if (what.equals("copy")) {
                GuiScreen.setClipboardString(ARGS);
                sender.sendMessage(new TextComponentString("[Multi-Core] Copied. Paste them into this profile's Java (JVM) "
                        + "arguments in your launcher, then restart the game.").setStyle(new Style().setColor(TextFormatting.GRAY)));
            } else if (what.equals("hide")) {
                hide();
                sender.sendMessage(new TextComponentString("[Multi-Core] This message won't show again. client.gcNotice in "
                        + "config/multicore.properties turns it off too.").setStyle(new Style().setColor(TextFormatting.GRAY)));
            } else {
                sender.sendMessage(new TextComponentString(getUsage(sender)));
            }
        }
    }
}
