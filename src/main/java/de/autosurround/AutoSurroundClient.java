package de.autosurround;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import org.lwjgl.glfw.GLFW;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import java.util.Set;

/**
 * Auto-Obsidian-Surround for Minecraft Java 1.21.11 with Fabric.
 *
 * Experimental air-place interaction first, with a legal-face fallback.
 * Server decides whether supportless placement is allowed; no guarantee of bypass.
 *
 * G toggles continuous surround upkeep. Four sides above ground + roof at y+2.
 * If roof has no supporting face, an optional single side pillar at y+1/y+2 is built.
 * No blocks are placed directly below the player's feet.
 */
public final class AutoSurroundClient implements ClientModInitializer {
    private static final Direction[] SIDES = {
            Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST
    };
    private static final KeyMapping.Category CATEGORY = KeyMapping.Category.register(
            Identifier.fromNamespaceAndPath("auto_obsidian_surround", "controls"));
    private final KeyMapping toggle = KeyBindingHelper.registerKeyBinding(new KeyMapping(
            "key.auto_obsidian_surround.toggle", InputConstants.Type.KEYSYM, GLFW.GLFW_KEY_G, CATEGORY));

    private boolean enabled;
    private BlockPos anchor;
    private BlockPos pending;
    private BlockPos aimed;
    private int pendingTicks;
    private int cooldownTicks;
    private int ticks;
    private int lastNoticeTick = -10000;
    private int slotBefore = -1;
    private boolean pendingAir;
    private int airRejects;
    private boolean airDisabled;
    private final Set<BlockPos> triedAir = new HashSet<>();
    private Direction pillarSide;
    private final Map<BlockPos, Integer> failedAttempts = new HashMap<>();
    private final Set<BlockPos> skipped = new HashSet<>();
    private final Config config = new Config();

    @Override
    public void onInitializeClient() {
        config.load();
        ClientTickEvents.END_CLIENT_TICK.register(this::onTick);
    }

    private void onTick(Minecraft mc) {
        ticks++;
        while (toggle.consumeClick()) {
            enabled = !enabled;
            reset(mc);
            if (mc.player != null) message(mc, enabled ? "Surround AN (G zum Ausschalten)" : "Surround AUS", true);
        }
        if (!enabled || mc.level == null || mc.player == null || mc.gameMode == null || mc.screen != null) return;

        LocalPlayer player = mc.player;
        BlockPos current = player.blockPosition();
        if (!current.equals(anchor)) {
            anchor = current.immutable();
            clearPending();
            aimed = null;
            failedAttempts.clear();
            skipped.clear();
            pillarSide = null;
            triedAir.clear();
            airRejects = 0;
            airDisabled = false;
            cooldownTicks = 0;
        }

        if (pending != null) {
            pendingTicks++;
            boolean present = mc.level.getBlockState(pending).is(Blocks.OBSIDIAN);
            // Allow at least two ticks: the client can temporarily predict placement.
            if (present && pendingTicks >= config.minConfirmTicks) {
                clearPending();
                cooldownTicks = config.placeDelayTicks;
            } else if (!present && pendingTicks >= config.confirmTimeoutTicks) {
                if (pendingAir) {
                    airRejects++;
                    if (airRejects >= config.airRejectLimit) {
                        airDisabled = true;
                        notice(mc, "AirPlace wurde abgelehnt; nutze erreichbare Seitenflächen", true);
                    }
                } else {
                    int attempts = failedAttempts.merge(pending, 1, Integer::sum);
                    if (attempts > config.maxRetries) {
                        skipped.add(pending);
                        notice(mc, "Server lehnt Platzierung ab: " + pending.toShortString(), true);
                    }
                }
                clearPending();
                cooldownTicks = config.retryDelayTicks;
            }
            return;
        }
        if (cooldownTicks > 0) { cooldownTicks--; return; }

        int obsidianSlot = findObsidian(player);
        if (obsidianSlot < 0) {
            notice(mc, "Kein Obsidian in der Hotbar (1–9)", true);
            return;
        }

        // Build nearest missing side first; never change the block below the player.
        List<BlockPos> sides = new ArrayList<>();
        for (Direction side : SIDES) sides.add(anchor.above(config.sideHeightOffset).relative(side));
        sides.sort(Comparator.comparingDouble(p -> player.getEyePosition().distanceToSqr(Vec3.atCenterOf(p))));
        for (BlockPos target : sides) {
            if (isMissing(mc, target) && place(mc, player, target, obsidianSlot)) return;
        }

        // 2. Roof at y+2. This may need a temporary/permanent support pillar.
        if (config.roofEnabled) {
            BlockPos roof = anchor.above(2);
            if (isMissing(mc, roof)) {
                if (place(mc, player, roof, obsidianSlot)) return;
                if (config.buildRoofSupport) {
                    if (pillarSide == null) pillarSide = bestPillarSide(mc, player);
                    if (pillarSide != null) {
                        BlockPos foot = anchor.relative(pillarSide);
                        // First build side wall at head level, then at roof level.
                        BlockPos middle = foot.above();
                        BlockPos upper = foot.above(2);
                        if (isMissing(mc, middle) && place(mc, player, middle, obsidianSlot)) return;
                        if (isMissing(mc, upper) && place(mc, player, upper, obsidianSlot)) return;
                        // If this pillar cannot progress, try a different one later.
                        if (skipped.contains(middle) || skipped.contains(upper)) pillarSide = null;
                    }
                }
            }
        }
        boolean allSidesOccupied = true;
        for (Direction side : SIDES) {
            if (isMissing(mc, anchor.above(config.sideHeightOffset).relative(side))) allSidesOccupied = false;
        }
        if (!allSidesOccupied || (config.roofEnabled && isMissing(mc, anchor.above(2)))) {
            notice(mc, "Warte: AirPlace serverseitig abgelehnt oder keine freie Fläche", false);
        }
        cooldownTicks = Math.max(config.placeDelayTicks, 4);
    }

    private boolean isMissing(Minecraft mc, BlockPos pos) {
        BlockState state = mc.level.getBlockState(pos);
        return !state.is(Blocks.OBSIDIAN) && state.canBeReplaced() && !skipped.contains(pos);
    }

    private boolean place(Minecraft mc, LocalPlayer player, BlockPos target, int obsidianSlot) {
        if (!isMissing(mc, target)) return false;
        if (target.getY() < anchor.getY()) return false; // never place below feet
        if (player.getBoundingBox().intersects(new AABB(target))) return false;
        if (!mc.level.getEntities(player, new AABB(target), e -> e.isAlive() && e.isPickable()).isEmpty()) return false;

        // In air-first mode, try a supportless BlockHitResult once per position.
        // This is *not* a bypass: vanilla/anti-cheat can reject it outright.
        boolean tryAir = config.airPlaceFirst && !airDisabled && !triedAir.contains(target);
        BlockHitResult hit = tryAir ? findAirHit(mc, player, target) : null;
        if (hit == null) tryAir = false;
        if (!tryAir) hit = findLegalFace(mc, player, target);
        if (hit == null) return false;

        if (player.getInventory().getSelectedSlot() != obsidianSlot) {
            if (!config.autoSwitch) return false;
            if (slotBefore < 0) slotBefore = player.getInventory().getSelectedSlot();
            player.getInventory().setSelectedSlot(obsidianSlot);
            // Vanilla interaction sends selected hotbar slot to server.
        }
        if (config.rotateToFace && !target.equals(aimed)) {
            lookAt(player, hit.getLocation());
            aimed = target.immutable();
            if (config.rotationLeadTicks > 0) {
                cooldownTicks = config.rotationLeadTicks;
                return true;
            }
        }
        aimed = null;
        if (tryAir) triedAir.add(target.immutable());
        // Server checks interaction validity; the client cannot force placement.
        mc.gameMode.useItemOn(player, InteractionHand.MAIN_HAND, hit);
        player.swing(InteractionHand.MAIN_HAND);
        pending = target.immutable();
        pendingAir = tryAir;
        pendingTicks = 0;
        return true;
    }

    /** Experimental air-interaction at the target, without touching the floor. */
    private BlockHitResult findAirHit(Minecraft mc, LocalPlayer player, BlockPos target) {
        Vec3 eye = player.getEyePosition();
        Vec3 point = Vec3.atCenterOf(target);
        double reach = Math.max(0, Math.min(config.maxReach, player.getBlockInteractionRange() - 0.1));
        if (eye.distanceToSqr(point) > reach * reach) return null;
        BlockHitResult trace = mc.level.clip(new ClipContext(
                eye, point, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, player));
        if (trace.getType() == HitResult.Type.BLOCK && !trace.getBlockPos().equals(target)) return null;
        // This air-position face is not supported on all servers.
        return new BlockHitResult(point, Direction.UP, target, false);
    }

    /** Reach, solid clickable face, and camera raycast must all match. */
    private BlockHitResult findLegalFace(Minecraft mc, LocalPlayer player, BlockPos target) {
        Vec3 eye = player.getEyePosition();
        double reach = Math.max(0, Math.min(config.maxReach, player.getBlockInteractionRange() - 0.15));
        if (reach < 1) return null;
        List<BlockHitResult> faces = new ArrayList<>();
        for (Direction towardSupport : Direction.values()) {
            BlockPos support = target.relative(towardSupport);
            BlockState supportState = mc.level.getBlockState(support);
            Direction face = towardSupport.getOpposite();
            if (!config.allowFloorSupport && towardSupport == Direction.DOWN) continue;
            if (!config.allowFloorSupport && support.getY() < anchor.getY()) continue;
            if (supportState.isAir() || !supportState.isFaceSturdy(mc.level, support, face)) continue;
            Vec3 point = Vec3.atCenterOf(support).add(
                    0.5 * face.getStepX(), 0.5 * face.getStepY(), 0.5 * face.getStepZ());
            if (eye.distanceToSqr(point) > reach * reach) continue;
            BlockHitResult trace = mc.level.clip(new ClipContext(
                    eye, point, ClipContext.Block.OUTLINE, ClipContext.Fluid.NONE, player));
            if (trace.getType() != HitResult.Type.BLOCK) continue;
            if (!trace.getBlockPos().equals(support) || trace.getDirection() != face) continue;
            faces.add(new BlockHitResult(point, face, support, false));
        }
        return faces.stream().min(Comparator.comparingDouble(h -> eye.distanceToSqr(h.getLocation()))).orElse(null);
    }

    private Direction bestPillarSide(Minecraft mc, LocalPlayer player) {
        Direction best = null;
        double bestDistance = Double.MAX_VALUE;
        for (Direction dir : SIDES) {
            BlockPos foot = anchor.relative(dir);
            BlockPos middle = foot.above();
            BlockPos upper = foot.above(2);
            if (skipped.contains(middle) || skipped.contains(upper)) continue;
            // A preexisting solid block is a valid support; never overwrite it.
            if (isMissing(mc, middle) && findLegalFace(mc, player, middle) == null) continue;
            double distance = player.getEyePosition().distanceToSqr(Vec3.atCenterOf(upper));
            if (distance < bestDistance) { bestDistance = distance; best = dir; }
        }
        return best;
    }

    private static void lookAt(LocalPlayer player, Vec3 point) {
        Vec3 delta = point.subtract(player.getEyePosition());
        double flat = Math.sqrt(delta.x * delta.x + delta.z * delta.z);
        player.setYRot((float) Math.toDegrees(Math.atan2(delta.z, delta.x)) - 90f);
        player.setXRot((float) -Math.toDegrees(Math.atan2(delta.y, flat)));
    }

    private static int findObsidian(LocalPlayer player) {
        for (int i = 0; i < 9; i++) {
            if (player.getInventory().getItem(i).is(Items.OBSIDIAN)) return i;
        }
        return -1;
    }

    private void reset(Minecraft mc) {
        anchor = null;
        clearPending();
        aimed = null;
        failedAttempts.clear();
        skipped.clear();
        triedAir.clear();
        airRejects = 0;
        airDisabled = false;
        pillarSide = null;
        cooldownTicks = 0;
        if (!enabled && slotBefore >= 0 && mc.player != null && config.restoreSlot) {
            mc.player.getInventory().setSelectedSlot(slotBefore);
        }
        slotBefore = -1;
    }

    private void clearPending() { pending = null; pendingTicks = 0; pendingAir = false; }

    private void message(Minecraft mc, String text, boolean actionbar) {
        if (mc.player != null) mc.player.displayClientMessage(Component.literal("[Surround] " + text), actionbar);
    }

    private void notice(Minecraft mc, String text, boolean important) {
        if (ticks - lastNoticeTick < 80) return;
        lastNoticeTick = ticks;
        if (important || config.debugMessages) message(mc, text, true);
    }

    private static final class Config {
        private final Path file = FabricLoader.getInstance().getConfigDir().resolve("auto-obsidian-surround.properties");
        private int placeDelayTicks = 0;
        private int minConfirmTicks = 2;
        private int rotationLeadTicks = 1;
        private int airRejectLimit = 3;
        private int sideHeightOffset = 1;
        private boolean airPlaceFirst = true;
        private boolean allowFloorSupport = false;
        private int confirmTimeoutTicks = 8;
        private int retryDelayTicks = 2;
        private int maxRetries = 2;
        private double maxReach = 4.4;
        private boolean roofEnabled = true;
        private boolean buildRoofSupport = true;
        private boolean autoSwitch = true;
        private boolean restoreSlot = true;
        private boolean rotateToFace = true;
        private boolean debugMessages = true;

        void load() {
            Properties data = new Properties();
            if (Files.exists(file)) {
                try (InputStream input = Files.newInputStream(file)) { data.load(input); }
                catch (IOException ignored) { }
            }
            placeDelayTicks = integer(data, "placeDelayTicks", placeDelayTicks, 0, 20);
            confirmTimeoutTicks = integer(data, "confirmTimeoutTicks", confirmTimeoutTicks, 3, 60);
            minConfirmTicks = integer(data, "minConfirmTicks", minConfirmTicks, 1, 10);
            rotationLeadTicks = integer(data, "rotationLeadTicks", rotationLeadTicks, 0, 5);
            airRejectLimit = integer(data, "airRejectLimit", airRejectLimit, 1, 16);
            sideHeightOffset = integer(data, "sideHeightOffset", sideHeightOffset, 0, 1);
            airPlaceFirst = bool(data, "airPlaceFirst", airPlaceFirst);
            allowFloorSupport = bool(data, "allowFloorSupport", allowFloorSupport);
            retryDelayTicks = integer(data, "retryDelayTicks", retryDelayTicks, 1, 40);
            maxRetries = integer(data, "maxRetries", maxRetries, 0, 10);
            maxReach = decimal(data, "maxReach", maxReach, 2.0, 4.5);
            roofEnabled = bool(data, "roofEnabled", roofEnabled);
            buildRoofSupport = bool(data, "buildRoofSupport", buildRoofSupport);
            autoSwitch = bool(data, "autoSwitch", autoSwitch);
            restoreSlot = bool(data, "restoreSlot", restoreSlot);
            rotateToFace = bool(data, "rotateToFace", rotateToFace);
            debugMessages = bool(data, "debugMessages", debugMessages);

            data.setProperty("placeDelayTicks", String.valueOf(placeDelayTicks));
            data.setProperty("confirmTimeoutTicks", String.valueOf(confirmTimeoutTicks));
            data.setProperty("minConfirmTicks", String.valueOf(minConfirmTicks));
            data.setProperty("rotationLeadTicks", String.valueOf(rotationLeadTicks));
            data.setProperty("airRejectLimit", String.valueOf(airRejectLimit));
            data.setProperty("sideHeightOffset", String.valueOf(sideHeightOffset));
            data.setProperty("airPlaceFirst", String.valueOf(airPlaceFirst));
            data.setProperty("allowFloorSupport", String.valueOf(allowFloorSupport));
            data.setProperty("retryDelayTicks", String.valueOf(retryDelayTicks));
            data.setProperty("maxRetries", String.valueOf(maxRetries));
            data.setProperty("maxReach", String.valueOf(maxReach));
            data.setProperty("roofEnabled", String.valueOf(roofEnabled));
            data.setProperty("buildRoofSupport", String.valueOf(buildRoofSupport));
            data.setProperty("autoSwitch", String.valueOf(autoSwitch));
            data.setProperty("restoreSlot", String.valueOf(restoreSlot));
            data.setProperty("rotateToFace", String.valueOf(rotateToFace));
            data.setProperty("debugMessages", String.valueOf(debugMessages));
            try {
                Files.createDirectories(file.getParent());
                try (OutputStream output = Files.newOutputStream(file)) {
                    data.store(output, "Auto Obsidian Surround 1.21.11 config (restart to reload)");
                }
            } catch (IOException ignored) { }
        }

        private static int integer(Properties p, String k, int fallback, int min, int max) {
            try { return Math.max(min, Math.min(max, Integer.parseInt(p.getProperty(k, String.valueOf(fallback))))); }
            catch (NumberFormatException e) { return fallback; }
        }
        private static double decimal(Properties p, String k, double fallback, double min, double max) {
            try { return Math.max(min, Math.min(max, Double.parseDouble(p.getProperty(k, String.valueOf(fallback))))); }
            catch (NumberFormatException e) { return fallback; }
        }
        private static boolean bool(Properties p, String k, boolean fallback) {
            return Boolean.parseBoolean(p.getProperty(k, String.valueOf(fallback)));
        }
    }
}
