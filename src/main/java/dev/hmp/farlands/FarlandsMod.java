package dev.hmp.farlands;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;

import com.mojang.logging.LogUtils;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.Holder;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.core.registries.Registries;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.chunk.PalettedContainer;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureStart;
import org.slf4j.Logger;

/**
 * Farlands
 *
 * Inside 12,550,820 blocks (on both x and z) the overworld is completely vanilla. Beyond that line,
 * on all four sides, newly generated chunks are rewritten column by column. The distance d is
 * counted outward from that line (square rings, so the corners match the sides):
 *
 *   d      0 - 12,400   plain Farlands
 *   d 12,400 - 12,600   void gap
 *   d 12,600 - 13,400   Farlands with vanilla structures
 *   d 13,400 - 14,400   biome-varied floating islands with vanilla structures
 *   d 14,400 - 15,900   snowy Spikelands
 *   d 15,900 - 16,700   Cherry Lands
 *   d 16,700 - 17,500   narrow Grasshills ridges
 *   d 17,500 - 18,300   narrow Sandhills ridges
 *   d 18,300 - 20,300   Sand Lands
 *   d 20,300 - 21,100   independently selected Overworld chunks
 *   d 21,100 - 24,300   repeating overworld chunks that decay
 *   d 24,300 - 25,300   floating Waterlands
 *   d 25,300 - 25,800   grassy Gridlands
 *   d        > 25,800   void
 *
 * The "Farlands" terrain is the old terrain noise breaking down past 12,550,820 blocks (see
 * FarlandsTerrain): tall stretched walls and curtains of stone from y=-64 up to about y=255.
 * The initial Farlands edge starts at full terrain density, without the previous erosion.
 * Each chunk is rewritten exactly once. A hidden marker block (structure void, which is invisible and has
 * no collision) is placed at the very top of the chunk, y=319, to remember that. After that the chunk
 * is never touched again, so builds, holes and schematics in the Farlands stay.
 */
public class FarlandsMod implements ModInitializer {
    // ---- tweak these -----------------------------------------------------------------------
    static final int EDGE = 12_550_820;     // where the Farlands start (x or z)
    static final int PLAIN = 12_400;        // plain stone Farlands
    static final int GAP = 200;             // void gap
    static final int STRUCTURE_LANDS = 800;
    static final int FLOATING_LANDS = 1_000;
    static final int SPIKELANDS = 1_500;
    static final int CHERRY_LANDS = 800;
    static final int GRASSHILLS = 800;
    static final int SANDHILLS = 800;
    static final int SAND_LANDS = 2_000;
    static final int CHUNK_LANDS = 800;
    static final int DECAYING_LANDS = 3_200;
    static final int WATER_LANDS = 1_000;
    static final int GRID_LANDS = 500;
    static final int TOP = 256;             // highest solid block
    static final int BOTTOM = -64;          // lowest solid block
    private static final int BUILD_TOP = 319;
    static final int WATER_LEVEL = BOTTOM + 20;
    private static final int SPIKE_SPACING = 32;
    private static final int SPIKE_HEIGHT = 250;
    private static final int SPIKE_MIN_WIDTH = 8;
    private static final int SPIKE_MAX_WIDTH = 14;
    private static final int WATER_DEPTH = 20;
    private static final int FLOATING_ISLAND_SPACING = 112;
    private static final int MAX_PENDING_TEMPLATE_REWRITES = 16;
    private static final int MAX_QUEUED_TEMPLATE_REWRITES = 32;
    // -----------------------------------------------------------------------------------------

    private static final int END_PLAIN = PLAIN;
    private static final int END_GAP = END_PLAIN + GAP;
    private static final int END_STRUCTURE_LANDS = END_GAP + STRUCTURE_LANDS;
    private static final int END_FLOATING_LANDS = END_STRUCTURE_LANDS + FLOATING_LANDS;
    private static final int END_SPIKELANDS = END_FLOATING_LANDS + SPIKELANDS;
    private static final int END_CHERRY_LANDS = END_SPIKELANDS + CHERRY_LANDS;
    private static final int END_GRASSHILLS = END_CHERRY_LANDS + GRASSHILLS;
    private static final int END_SANDHILLS = END_GRASSHILLS + SANDHILLS;
    private static final int END_SAND_LANDS = END_SANDHILLS + SAND_LANDS;
    private static final int END_CHUNK_LANDS = END_SAND_LANDS + CHUNK_LANDS;
    private static final int END_DECAYING_LANDS = END_CHUNK_LANDS + DECAYING_LANDS;
    private static final int END_WATER_LANDS = END_DECAYING_LANDS + WATER_LANDS;
    private static final int END_GRID_LANDS = END_WATER_LANDS + GRID_LANDS;

    private static FarlandsTerrain generator;
    private static long generatorSeed;

    private static byte[] terrainFor(ServerLevel level, int chunkX, int chunkZ) {
        long seed = level.getSeed();
        if (generator == null || generatorSeed != seed) {
            generator = new FarlandsTerrain(seed);
            generatorSeed = seed;
        }
        return generator.generate(chunkX, chunkZ);
    }

    private static final BlockState MARKER = Blocks.STRUCTURE_VOID.defaultBlockState();
    private static final Logger LOGGER = LogUtils.getLogger();
    private static final Set<Long> PENDING_TEMPLATE_REWRITES = new HashSet<>();
    private static final Deque<PendingTemplateRewrite> READY_TEMPLATE_REWRITES = new ArrayDeque<>();
    private static boolean warnedAboutPendingLimit;
    private static boolean warnedAboutQueueLimit;

    private record PendingTemplateRewrite(ServerLevel level, LevelChunk chunk, long key,
                                          Map<Long, LevelChunk> templates) {}

    private enum Mode {
        VANILLA, VOID, FARLANDS, STRUCTURE_FARLANDS, FLOATING_LANDS, SPIKELANDS, CHERRY_LANDS,
        GRASSHILLS, SANDHILLS,
        SAND_LANDS, CHUNK_LANDS, DECAYING_LANDS, WATER_LANDS, GRID_LANDS
    }

    private static final BlockState AIR = Blocks.AIR.defaultBlockState();

    @Override
    public void onInitialize() {
        BaseCopier.init();
        // The rewrite is deterministic, so it is safe to run on every chunk load: a chunk that was
        // already rewritten needs no changes and is skipped quickly.
        ServerChunkEvents.CHUNK_LOAD.register((level, chunk) -> {
            if (level.dimension() == Level.OVERWORLD) rewrite(level, chunk);
        });
        ServerTickEvents.END_WORLD_TICK.register(level -> {
            if (level.dimension() == Level.OVERWORLD) processPendingTemplateRewrite(level);
        });
        ServerLifecycleEvents.SERVER_STOPPING.register(server -> {
            PENDING_TEMPLATE_REWRITES.clear();
            READY_TEMPLATE_REWRITES.clear();
        });
    }

    // ---- zones -----------------------------------------------------------------------------

    private static Mode modeAt(int x, int z) {
        int d = Math.max(Math.abs(x), Math.abs(z)) - EDGE;
        if (d < 0) return Mode.VANILLA;
        if (d < END_PLAIN) return Mode.FARLANDS;
        if (d < END_GAP) return Mode.VOID;
        if (d < END_STRUCTURE_LANDS) return Mode.STRUCTURE_FARLANDS;
        if (d < END_FLOATING_LANDS) return Mode.FLOATING_LANDS;
        if (d < END_SPIKELANDS) return Mode.SPIKELANDS;
        if (d < END_CHERRY_LANDS) return Mode.CHERRY_LANDS;
        if (d < END_GRASSHILLS) return Mode.GRASSHILLS;
        if (d < END_SANDHILLS) return Mode.SANDHILLS;
        if (d < END_SAND_LANDS) return Mode.SAND_LANDS;
        if (d < END_CHUNK_LANDS) return Mode.CHUNK_LANDS;
        if (d < END_DECAYING_LANDS) return Mode.DECAYING_LANDS;
        if (d < END_WATER_LANDS) return Mode.WATER_LANDS;
        if (d < END_GRID_LANDS) return Mode.GRID_LANDS;
        return Mode.VOID;
    }

    // ---- chunk rewrite ---------------------------------------------------------------------

    private static void rewrite(ServerLevel level, LevelChunk chunk) {
        if (!shouldRewrite(chunk)) return;
        Map<Long, ChunkPos> templatePositions = requiredTemplatePositions(level.getSeed(), chunk);
        if (templatePositions.isEmpty()) {
            rewriteReady(level, chunk, Map.of());
            return;
        }

        long targetKey = chunkKey(chunk.getPos().x, chunk.getPos().z);
        if (PENDING_TEMPLATE_REWRITES.contains(targetKey)) return;
        if (PENDING_TEMPLATE_REWRITES.size() >= MAX_PENDING_TEMPLATE_REWRITES) {
            if (!warnedAboutPendingLimit) {
                LOGGER.warn("Farlands: template request limit reached; deferring local chunk rewrites to avoid server stalls");
                warnedAboutPendingLimit = true;
            }
            enqueueLocalFallback(level, chunk, targetKey);
            return;
        }
        PENDING_TEMPLATE_REWRITES.add(targetKey);

        Map<Long, CompletableFuture<LevelChunk>> futures = new HashMap<>();
        try {
            for (Map.Entry<Long, ChunkPos> entry : templatePositions.entrySet()) {
                ChunkPos sourcePos = entry.getValue();
                LevelChunk loaded = level.getChunkSource().getChunkNow(sourcePos.x, sourcePos.z);
                CompletableFuture<LevelChunk> future = loaded == null
                        ? fullChunkFuture(level, sourcePos) : CompletableFuture.completedFuture(loaded);
                futures.put(entry.getKey(), future);
            }
        } catch (RuntimeException exception) {
            PENDING_TEMPLATE_REWRITES.remove(targetKey);
            LOGGER.error("Farlands: could not request an Overworld template; using the local generated chunk",
                    exception);
            enqueueLocalFallback(level, chunk, targetKey);
            return;
        }
        CompletableFuture.allOf(futures.values().toArray(CompletableFuture[]::new))
                .whenCompleteAsync((ignored, error) -> {
                    if (level.getChunkSource().getChunkNow(chunk.getPos().x, chunk.getPos().z) != chunk
                            || !shouldRewrite(chunk)) {
                        PENDING_TEMPLATE_REWRITES.remove(targetKey);
                        return;
                    }
                    if (error != null) {
                        LOGGER.error("Farlands: could not load an Overworld template; using the local generated chunk",
                                error);
                        enqueueReadyRewrite(level, chunk, targetKey, Map.of());
                        return;
                    }
                    Map<Long, LevelChunk> templates = new HashMap<>();
                    futures.forEach((key, future) -> templates.put(key, future.join()));
                    enqueueReadyRewrite(level, chunk, targetKey, templates);
                }, level.getServer());
    }

    private static void enqueueLocalFallback(ServerLevel level, LevelChunk chunk, long targetKey) {
        if (READY_TEMPLATE_REWRITES.size() >= MAX_QUEUED_TEMPLATE_REWRITES) {
            if (!warnedAboutQueueLimit) {
                LOGGER.warn("Farlands: rewrite queue is full; overloaded chunks will retry when loaded again");
                warnedAboutQueueLimit = true;
            }
            return;
        }
        PENDING_TEMPLATE_REWRITES.add(targetKey);
        enqueueReadyRewrite(level, chunk, targetKey, Map.of());
    }

    private static void enqueueReadyRewrite(ServerLevel level, LevelChunk chunk, long targetKey,
                                            Map<Long, LevelChunk> templates) {
        READY_TEMPLATE_REWRITES.addLast(new PendingTemplateRewrite(level, chunk, targetKey, templates));
    }

    private static void processPendingTemplateRewrite(ServerLevel level) {
        PendingTemplateRewrite pending = READY_TEMPLATE_REWRITES.peekFirst();
        if (pending == null || pending.level() != level) return;
        READY_TEMPLATE_REWRITES.removeFirst();
        PENDING_TEMPLATE_REWRITES.remove(pending.key());
        LevelChunk chunk = pending.chunk();
        if (level.getChunkSource().getChunkNow(chunk.getPos().x, chunk.getPos().z) != chunk) return;
        if (!shouldRewrite(chunk)) return;
        rewriteReady(level, chunk, pending.templates());
        sendRewrittenChunk(level, chunk);
    }

    static boolean isTemplateRewritePending(LevelChunk chunk) {
        return PENDING_TEMPLATE_REWRITES.contains(chunkKey(chunk.getPos().x, chunk.getPos().z));
    }

    private static void sendRewrittenChunk(ServerLevel level, LevelChunk chunk) {
        ChunkPos pos = chunk.getPos();
        ClientboundLevelChunkWithLightPacket packet = new ClientboundLevelChunkWithLightPacket(
                chunk, level.getChunkSource().getLightEngine(), null, null);
        for (ServerPlayer player : level.players()) {
            if (level.getChunkSource().chunkMap.isChunkTracked(player, pos.x, pos.z)) {
                player.connection.send(packet);
            }
        }
    }

    private static CompletableFuture<LevelChunk> fullChunkFuture(ServerLevel level, ChunkPos pos) {
        return level.getChunkSource().getChunkFuture(pos.x, pos.z, ChunkStatus.FULL, true)
                .thenApply(result -> {
                    if (!result.isSuccess()) throw new CompletionException(
                            new IllegalStateException(result.getError()));
                    ChunkAccess access = result.orElseThrow(() ->
                            new IllegalStateException("Chunk request completed without a result"));
                    if (access instanceof LevelChunk fullChunk) return fullChunk;
                    throw new CompletionException(new IllegalStateException(
                            "Full chunk request returned " + access.getClass().getName()));
                });
    }

    private static Map<Long, ChunkPos> requiredTemplatePositions(long seed, LevelChunk chunk) {
        Map<Long, ChunkPos> positions = new HashMap<>();
        int minX = chunk.getPos().getMinBlockX();
        int minZ = chunk.getPos().getMinBlockZ();
        ChunkPos chunkTemplate = null;
        for (int lx = 0; lx < 16; lx++) {
            for (int lz = 0; lz < 16; lz++) {
                int x = minX + lx;
                int z = minZ + lz;
                Mode mode = modeAt(x, z);
                ChunkPos source = null;
                if (mode == Mode.CHUNK_LANDS) {
                    if (chunkTemplate == null) chunkTemplate = randomChunkTemplatePosition(
                            seed, chunk.getPos().x, chunk.getPos().z);
                    source = chunkTemplate;
                } else if (mode == Mode.DECAYING_LANDS) {
                    source = decayTemplatePosition(seed, x, z);
                }
                if (source != null) positions.put(chunkKey(source.x, source.z), source);
            }
        }
        return positions;
    }

    private static ChunkPos randomChunkTemplatePosition(long seed, int targetChunkX, int targetChunkZ) {
        long hash = mix(seed, targetChunkX, targetChunkZ, 0xC8A11L);
        int sourceChunkX = (int) Long.remainderUnsigned(hash, 100_001L) - 50_000;
        int sourceChunkZ = (int) Long.remainderUnsigned(hash >>> 11, 100_001L) - 50_000;
        return new ChunkPos(sourceChunkX, sourceChunkZ);
    }

    private static boolean shouldRewrite(LevelChunk chunk) {
        ChunkPos cp = chunk.getPos();
        int minX = cp.getMinBlockX();
        int minZ = cp.getMinBlockZ();

        // Chunks completely inside the vanilla world are left alone.
        int far = Math.max(Math.max(Math.abs(minX), Math.abs(minX + 15)), Math.max(Math.abs(minZ), Math.abs(minZ + 15)));
        if (far < EDGE) return false;

        // Already processed once? Then leave the chunk alone, so player changes are kept.
        BlockPos marker = new BlockPos(minX, 319, minZ);
        if (chunk.getBlockState(marker).is(Blocks.STRUCTURE_VOID)) return false;
        // A chunk that players have already spent time in (from an older version of this mod) is adopted
        // as it is, with its builds and holes, instead of being rewritten again.
        if (chunk.getInhabitedTime() > 0L) {
            chunk.setBlockState(marker, MARKER, 0);
            return false;
        }
        return true;
    }

    private static void rewriteReady(ServerLevel level, LevelChunk chunk, Map<Long, LevelChunk> templates) {
        ChunkPos cp = chunk.getPos();
        int minX = cp.getMinBlockX();
        int minZ = cp.getMinBlockZ();
        BlockPos marker = new BlockPos(minX, 319, minZ);

        boolean hasStructureLands = false;
        boolean hasCherryLands = false;
        boolean hasTemplateLands = false;
        for (int lx = 0; lx < 16; lx++) {
            for (int lz = 0; lz < 16; lz++) {
                Mode mode = modeAt(minX + lx, minZ + lz);
                hasStructureLands |= mode == Mode.STRUCTURE_FARLANDS || mode == Mode.FLOATING_LANDS;
                hasCherryLands |= mode == Mode.CHERRY_LANDS;
                hasTemplateLands |= mode == Mode.CHUNK_LANDS || mode == Mode.DECAYING_LANDS;
            }
        }
        List<BoundingBox> boxes = hasStructureLands ? structureBoxes(level, cp, minX, minZ) : null;
        BlockState[] cherryTrees = hasCherryLands ? cherryTreeBlocks(level.getSeed(), minX, minZ) : null;
        byte[] terrain = null;
        boolean changed = false;
        for (int lx = 0; lx < 16; lx++) {
            for (int lz = 0; lz < 16; lz++) {
                int x = minX + lx;
                int z = minZ + lz;
                Mode mode = modeAt(x, z);
                if (mode == Mode.VANILLA) continue;
                int d = Math.max(Math.abs(x), Math.abs(z)) - EDGE;
                if ((mode == Mode.FARLANDS || mode == Mode.STRUCTURE_FARLANDS || mode == Mode.SAND_LANDS)
                        && terrain == null) {
                    terrain = terrainFor(level, minX >> 4, minZ >> 4);
                }
                int surface = surfaceHeight(level.getSeed(), mode, x, z);
                int[] sandDepths = mode == Mode.SAND_LANDS ? surfaceDepths(terrain, lx, lz) : null;
                double islandShape = mode == Mode.FLOATING_LANDS
                        ? floatingIslandShape(level.getSeed(), x, z) : 0.0D;
                int islandTop = mode == Mode.FLOATING_LANDS
                        ? chunk.getHeight(Heightmap.Types.OCEAN_FLOOR, lx, lz) - 1 : 0;
                boolean xMajor = Math.abs(x) >= Math.abs(z);
                int minorCoordinate = xMajor ? z : x;
                int radialLocal = Math.floorMod(d - END_CHUNK_LANDS, 16);
                int angularLocal = Math.floorMod(minorCoordinate, 16);
                long radialBand = Math.floorDiv((long) d - END_CHUNK_LANDS, 16L);
                ChunkPos sourcePosition = mode == Mode.CHUNK_LANDS
                        ? randomChunkTemplatePosition(level.getSeed(), cp.x, cp.z)
                        : mode == Mode.DECAYING_LANDS
                        ? decayTemplatePosition(level.getSeed(), x, z) : null;
                LevelChunk template = sourcePosition == null ? null
                        : templates.get(chunkKey(sourcePosition.x, sourcePosition.z));
                BlockPos columnTemplatePosition = template == null ? null
                        : templatePosition(template, mode, x, z, lx, lz);
                BlockPos.MutableBlockPos templatePosition = template == null
                        ? null : new BlockPos.MutableBlockPos(columnTemplatePosition.getX(), BOTTOM,
                                columnTemplatePosition.getZ());

                for (int si = 0; si < chunk.getSectionsCount(); si++) {
                    LevelChunkSection section = chunk.getSection(si);
                    int baseY = chunk.getSectionYFromSectionIndex(si) << 4;
                    for (int ly = 0; ly < 16; ly++) {
                        int y = baseY + ly;
                        BlockState current = section.getBlockState(lx, ly, lz);
                        BlockState tree = cherryTrees == null || y < BOTTOM || y > TOP
                                ? null : cherryTrees[FarlandsTerrain.index(lx, lz, y)];
                        if (templatePosition != null) templatePosition.set(columnTemplatePosition.getX(), y,
                                columnTemplatePosition.getZ());
                        BlockState want = wanted(mode, boxes, terrain, sandDepths, template, templatePosition,
                                tree, surface, islandShape, islandTop, current, lx, lz, x, y, z, d, radialBand,
                                radialLocal, angularLocal, level.getSeed());
                        if (want == null) continue; // keep what vanilla generated
                        if (section.getBlockState(lx, ly, lz) != want) {
                            section.setBlockState(lx, ly, lz, want, false);
                            changed = true;
                        }
                    }
                }
            }
        }

        if (changed) {
            // Drop block entities (chests, spawners, ...) whose block no longer exists.
            for (BlockPos pos : new ArrayList<>(chunk.getBlockEntitiesPos())) {
                if (!chunk.getBlockState(pos).hasBlockEntity()) chunk.removeBlockEntity(pos);
            }

            Heightmap.primeHeightmaps(chunk, EnumSet.of(
                    Heightmap.Types.MOTION_BLOCKING,
                    Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                    Heightmap.Types.OCEAN_FLOOR,
                    Heightmap.Types.WORLD_SURFACE));
        }

        if (hasTemplateLands) {
            copyTemplateBlockEntities(level, chunk, level.getSeed(), minX, minZ, templates);
        }
        replaceFarlandsBiomes(level, chunk);

        // Remember that this chunk is done. Placing a block through the normal method also flags the
        // chunk as unsaved, so everything above is written to disk.
        chunk.setBlockState(marker, MARKER, 0);
    }

    /** Returns the block that should be at x,y,z, or null to keep the vanilla block. */
    private static BlockState wanted(Mode mode, List<BoundingBox> boxes, byte[] terrain, int[] sandDepths,
                                     LevelChunk template, BlockPos templatePosition, BlockState tree,
                                     int surface, double islandShape, int islandTop, BlockState current,
                                     int lx, int lz, int x, int y, int z, int d, long radialBand,
                                     int radialLocal, int angularLocal, long seed) {
        switch (mode) {
            case VOID:
                return AIR;
            case FARLANDS:
                return terrainBlock(terrain, lx, lz, y);
            case STRUCTURE_FARLANDS:
                if (boxes != null) {
                    for (BoundingBox box : boxes) {
                        if (box.isInside(x, y, z)) {
                            // Keep the entire piece bounds so natural building materials remain intact.
                            BlockState inactive = inactiveStructureBlock(current);
                            return inactive == current ? null : inactive;
                        }
                    }
                }
                return terrainBlock(terrain, lx, lz, y);
            case FLOATING_LANDS: {
                if (boxes != null) {
                    for (BoundingBox box : boxes) {
                        if (box.isInside(x, y, z)) {
                            BlockState inactive = inactiveStructureBlock(current);
                            return inactive == current ? null : inactive;
                        }
                    }
                }
                if (islandShape <= 0.0D) return AIR;
                int islandBottom = islandTop - 8 - (int) Math.round(islandShape * 42.0D);
                if (y < islandBottom) return AIR;
                if (y > islandTop) {
                    return current.isAir() || !current.getFluidState().isEmpty()
                            ? AIR : inactiveStructureBlock(current);
                }
                return current.isAir() || !current.getFluidState().isEmpty()
                        ? Blocks.STONE.defaultBlockState() : inactiveStructureBlock(current);
            }
            case SPIKELANDS:
                return layeredTerrain(y, surface, Blocks.STONE.defaultBlockState(),
                        Blocks.SNOW_BLOCK.defaultBlockState(), 1, Blocks.SNOW_BLOCK.defaultBlockState());
            case CHERRY_LANDS:
                if (tree != null) return tree;
                return layeredTerrain(y, surface, Blocks.STONE.defaultBlockState(),
                        Blocks.DIRT.defaultBlockState(), 3, Blocks.GRASS_BLOCK.defaultBlockState());
            case GRASSHILLS:
                return layeredTerrain(y, surface, Blocks.STONE.defaultBlockState(),
                        Blocks.DIRT.defaultBlockState(), 3, Blocks.GRASS_BLOCK.defaultBlockState());
            case SANDHILLS:
                return layeredSand(y, surface);
            case SAND_LANDS: {
                BlockState original = terrainBlock(terrain, lx, lz, y);
                if (original.isAir()) return AIR;
                int depth = sandDepths[y - BOTTOM];
                if (depth < 2) return Blocks.SAND.defaultBlockState();
                if (depth < 6) return Blocks.SANDSTONE.defaultBlockState();
                return Blocks.STONE.defaultBlockState();
            }
            case CHUNK_LANDS:
                return inactiveStructureBlock(template == null
                        ? current : template.getBlockState(templatePosition));
            case DECAYING_LANDS: {
                if (template == null) return inactiveStructureBlock(current);
                double decayProgress = (d - END_CHUNK_LANDS) / (double) DECAYING_LANDS;
                if (y < BOTTOM || y > TOP) return AIR;
                BlockState source = template.getBlockState(templatePosition);
                double density = 1.0D - decayProgress;
                // Use a different mask for each repeated band so the terrain thins gradually.
                long decaySalt = seed ^ (radialBand * 0x5EEDL);
                if (source.isAir() || (!source.hasBlockEntity()
                        && cellRandom(radialLocal, y, angularLocal, decaySalt) >= density)) return AIR;
                return inactiveStructureBlock(source);
            }
            case WATER_LANDS:
                return y >= WATER_LEVEL && y < WATER_LEVEL + WATER_DEPTH
                        ? Blocks.WATER.defaultBlockState() : AIR;
            case GRID_LANDS: {
                return y >= BOTTOM && y <= TOP
                        && Math.floorMod(x, 4) == 0 && Math.floorMod(y, 4) == 0
                        && Math.floorMod(z, 4) == 0
                        ? Blocks.GRASS_BLOCK.defaultBlockState() : AIR;
            }
            default:
                return current;
        }
    }

    private static BlockState layeredTerrain(int y, int surface, BlockState base, BlockState subsurface,
                                             int subsurfaceDepth, BlockState top) {
        if (y > surface) return AIR;
        if (y == surface) return top;
        if (y >= surface - subsurfaceDepth) return subsurface;
        return base;
    }

    private static BlockState layeredSand(int y, int surface) {
        if (y > surface) return AIR;
        if (y >= surface - 3) return Blocks.SAND.defaultBlockState();
        if (y >= surface - 7) return Blocks.SANDSTONE.defaultBlockState();
        return Blocks.STONE.defaultBlockState();
    }

    private static BlockState inactiveStructureBlock(BlockState state) {
        if (state.is(Blocks.SPAWNER)) return Blocks.CRYING_OBSIDIAN.defaultBlockState();
        if (state.is(Blocks.TRIAL_SPAWNER)) return Blocks.TUFF_BRICKS.defaultBlockState();
        if (state.is(Blocks.VAULT)) return Blocks.CHISELED_TUFF.defaultBlockState();
        if (state.is(Blocks.TUFF)) return Blocks.STONE.defaultBlockState();
        return state;
    }

    private static int[] surfaceDepths(byte[] terrain, int lx, int lz) {
        int[] depths = new int[FarlandsTerrain.HEIGHT];
        int depth = 0;
        boolean solidAbove = false;
        for (int y = TOP - 1; y >= BOTTOM; y--) {
            if (terrainBlock(terrain, lx, lz, y).isAir()) {
                depths[y - BOTTOM] = -1;
                depth = 0;
                solidAbove = false;
            } else {
                depths[y - BOTTOM] = solidAbove ? ++depth : 0;
                solidAbove = true;
            }
        }
        return depths;
    }

    private static int surfaceHeight(long seed, Mode mode, int x, int z) {
        if (mode == Mode.SPIKELANDS) {
            int base = 65 + (int) Math.round(smoothNoise(seed, x, z, 48, 101L) * 7.0D);
            int spacing = SPIKE_SPACING;
            int tileX = Math.floorDiv(x, spacing);
            int tileZ = Math.floorDiv(z, spacing);
            double peak = 0.0D;
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    long h = mix(seed, tileX + dx, tileZ + dz, 313L);
                    int width = SPIKE_MIN_WIDTH + (int) Long.remainderUnsigned(h >>> 15,
                            SPIKE_MAX_WIDTH - SPIKE_MIN_WIDTH + 1);
                    double peakX = (tileX + dx) * spacing + 32
                            + Long.remainderUnsigned(h, 17L) + (width - 1) / 2.0D;
                    double peakZ = (tileZ + dz) * spacing + 32
                            + Long.remainderUnsigned(h >>> 7, 17L) + (width - 1) / 2.0D;
                    double distance = Math.sqrt((x - peakX) * (x - peakX)
                            + (z - peakZ) * (z - peakZ));
                    double radius = width / 2.0D;
                    if (distance < radius) {
                        peak = Math.max(peak, SPIKE_HEIGHT * (1.0D - distance / radius));
                    }
                }
            }
            return Math.min(BUILD_TOP, base + (int) Math.round(peak));
        }
        if (mode == Mode.CHERRY_LANDS) {
            double terraces = smoothNoise(seed, x, z, 112, 911L) * 30.0D
                    + smoothNoise(seed, x, z, 40, 173L) * 10.0D;
            return 68 + Math.floorDiv((int) Math.round(terraces), 3) * 3;
        }
        if (mode == Mode.GRASSHILLS) {
            return ridgedSurface(seed, x, z, 0x6A551L);
        }
        if (mode == Mode.SANDHILLS) {
            return ridgedSurface(seed, x, z, 0x5A4D1L);
        }
        return 64;
    }

    private static int ridgedSurface(long seed, int x, int z, long salt) {
        int spacing = 72;
        int tileX = Math.floorDiv(x, spacing);
        int tileZ = Math.floorDiv(z, spacing);
        double ridgeHeight = 0.0D;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                long hash = mix(seed, tileX + dx, tileZ + dz, salt);
                int centerX = (tileX + dx) * spacing + spacing / 2
                        + (int) Long.remainderUnsigned(hash, spacing / 2L) - spacing / 4;
                int centerZ = (tileZ + dz) * spacing + spacing / 2
                        + (int) Long.remainderUnsigned(hash >>> 9, spacing / 2L) - spacing / 4;
                double angle = Long.remainderUnsigned(hash >>> 18, 360L) * Math.PI / 180.0D;
                double offsetX = x - centerX;
                double offsetZ = z - centerZ;
                double along = Math.abs(offsetX * Math.cos(angle) + offsetZ * Math.sin(angle));
                double across = Math.abs(-offsetX * Math.sin(angle) + offsetZ * Math.cos(angle));
                double halfLength = 46.0D + Long.remainderUnsigned(hash >>> 27, 29L);
                double halfWidth = 8.0D + Long.remainderUnsigned(hash >>> 36, 5L);
                double alongShape = 1.0D - smooth(Math.min(1.0D, along / halfLength));
                double acrossShape = 1.0D - Math.min(1.0D, across / halfWidth);
                double height = 72.0D + Long.remainderUnsigned(hash >>> 45, 49L);
                ridgeHeight = Math.max(ridgeHeight, height * alongShape * acrossShape);
            }
        }
        double valley = 61.0D + smoothNoise(seed, x, z, 96, salt ^ 0x4A11L) * 5.0D
                + smoothNoise(seed, x, z, 28, salt ^ 0x7B19L) * 3.0D;
        return (int) Math.round(valley + ridgeHeight);
    }

    private static double floatingIslandShape(long seed, int x, int z) {
        int spacing = FLOATING_ISLAND_SPACING;
        int tileX = Math.floorDiv(x, spacing);
        int tileZ = Math.floorDiv(z, spacing);
        double shape = 0.0D;
        double edgeVariation = smoothNoise(seed, x, z, 19, 0x1A5E1L) * 0.18D
                + smoothNoise(seed, x, z, 7, 0x1A5E2L) * 0.06D;
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                long hash = mix(seed, tileX + dx, tileZ + dz, 0xF10A71L);
                int centerX = (tileX + dx) * spacing + spacing / 2
                        + (int) Long.remainderUnsigned(hash, 49L) - 24;
                int centerZ = (tileZ + dz) * spacing + spacing / 2
                        + (int) Long.remainderUnsigned(hash >>> 7, 49L) - 24;
                double angle = Long.remainderUnsigned(hash >>> 14, 360L) * Math.PI / 180.0D;
                double offsetX = x - centerX;
                double offsetZ = z - centerZ;
                double along = offsetX * Math.cos(angle) + offsetZ * Math.sin(angle);
                double across = -offsetX * Math.sin(angle) + offsetZ * Math.cos(angle);
                double radiusX = 34.0D + Long.remainderUnsigned(hash >>> 23, 15L);
                double radiusZ = 22.0D + Long.remainderUnsigned(hash >>> 32, 11L);
                double distance = Math.sqrt(along * along / (radiusX * radiusX)
                        + across * across / (radiusZ * radiusZ));
                shape = Math.max(shape, 1.0D - distance + edgeVariation);
            }
        }
        return shape;
    }

    private static ChunkPos decayTemplatePosition(long seed, int x, int z) {
        boolean xMajor = Math.abs(x) >= Math.abs(z);
        int major = xMajor ? x : z;
        int minor = xMajor ? z : x;
        long angularBand = Math.floorDiv((long) minor, 16L);
        long orientation = (xMajor ? 1L : 2L) * (major < 0 ? -1L : 1L);
        long hash = mix(seed, angularBand, orientation, 0xD3CA7L);
        int distanceIntoChunkLands = 16 + (int) Long.remainderUnsigned(hash, CHUNK_LANDS - 32L);
        int sourceRadius = EDGE + END_SAND_LANDS + distanceIntoChunkLands;
        int targetRadius = Math.max(Math.abs(x), Math.abs(z));
        int sourceMajor = Integer.signum(major) * sourceRadius;
        int sourceMinor = Integer.signum(minor)
                * (int) Math.round(Math.abs((long) minor) * sourceRadius / (double) targetRadius);
        int sourceX = xMajor ? sourceMajor : sourceMinor;
        int sourceZ = xMajor ? sourceMinor : sourceMajor;
        return new ChunkPos(sourceX >> 4, sourceZ >> 4);
    }

    private static long chunkKey(int chunkX, int chunkZ) {
        return ((long) chunkX << 32) ^ (chunkZ & 0xFFFFFFFFL);
    }

    private static BlockPos templatePosition(LevelChunk template, Mode mode, int x, int z, int lx, int lz) {
        int sourceX = lx;
        int sourceZ = lz;
        if (mode == Mode.DECAYING_LANDS) {
            boolean xMajor = Math.abs(x) >= Math.abs(z);
            int radial = Math.floorMod(Math.max(Math.abs(x), Math.abs(z)) - EDGE - END_CHUNK_LANDS, 16);
            int angular = Math.floorMod(xMajor ? z : x, 16);
            sourceX = xMajor ? radial : angular;
            sourceZ = xMajor ? angular : radial;
        }
        return new BlockPos(template.getPos().getMinBlockX() + sourceX, 0,
                template.getPos().getMinBlockZ() + sourceZ);
    }

    private static void replaceFarlandsBiomes(ServerLevel level, LevelChunk chunk) {
        int minX = chunk.getPos().getMinBlockX();
        int minZ = chunk.getPos().getMinBlockZ();
        Holder<Biome> voidBiome = level.registryAccess().lookupOrThrow(Registries.BIOME).getOrThrow(Biomes.THE_VOID);
        LevelChunkSection[] sections = chunk.getSections();

        for (int sectionIndex = 0; sectionIndex < sections.length; sectionIndex++) {
            LevelChunkSection targetSection = sections[sectionIndex];
            PalettedContainer<Holder<Biome>> biomes = targetSection.getBiomes().copy();
            for (int qx = 0; qx < 4; qx++) {
                for (int qz = 0; qz < 4; qz++) {
                    int x = minX + qx * 4 + 2;
                    int z = minZ + qz * 4 + 2;
                    Mode mode = modeAt(x, z);
                    if (mode == Mode.VANILLA) continue;

                    for (int qy = 0; qy < 4; qy++) {
                        biomes.set(qx, qy, qz, voidBiome);
                    }
                }
            }
            sections[sectionIndex] = new LevelChunkSection(targetSection.getStates().copy(), biomes);
        }
        chunk.setLightCorrect(false);
    }

    private static void copyTemplateBlockEntities(ServerLevel level, LevelChunk target, long seed,
                                                  int minX, int minZ,
                                                  Map<Long, LevelChunk> templates) {
        Map<Long, Map<Long, List<BlockPos>>> blockEntitiesByTemplate = new HashMap<>();
        long targetKey = chunkKey(target.getPos().x, target.getPos().z);
        List<BlockPos> oldPositions = new ArrayList<>(target.getBlockEntitiesPos());
        for (BlockPos pos : oldPositions) {
            Mode mode = modeAt(pos.getX(), pos.getZ());
            if (mode != Mode.CHUNK_LANDS && mode != Mode.DECAYING_LANDS) continue;
            ChunkPos sourcePosition = mode == Mode.CHUNK_LANDS
                    ? randomChunkTemplatePosition(seed, target.getPos().x, target.getPos().z)
                    : decayTemplatePosition(seed, pos.getX(), pos.getZ());
            long sourceKey = chunkKey(sourcePosition.x, sourcePosition.z);
            if (templates.containsKey(sourceKey) && sourceKey != targetKey) {
                target.removeBlockEntity(pos);
            }
        }

        for (int lx = 0; lx < 16; lx++) {
            for (int lz = 0; lz < 16; lz++) {
                int x = minX + lx;
                int z = minZ + lz;
                Mode mode = modeAt(x, z);
                if (mode != Mode.CHUNK_LANDS && mode != Mode.DECAYING_LANDS) continue;
                ChunkPos sourcePosition = mode == Mode.CHUNK_LANDS
                        ? randomChunkTemplatePosition(seed, target.getPos().x, target.getPos().z)
                        : decayTemplatePosition(seed, x, z);
                LevelChunk source = templates.get(chunkKey(sourcePosition.x, sourcePosition.z));
                if (source == null || source == target) continue;
                boolean xMajor = Math.abs(x) >= Math.abs(z);
                int d = Math.max(Math.abs(x), Math.abs(z)) - EDGE;
                int radialLocal = Math.floorMod(d - END_CHUNK_LANDS, 16);
                int angularLocal = Math.floorMod(xMajor ? z : x, 16);
                int sourceX = source.getPos().getMinBlockX()
                        + (mode == Mode.CHUNK_LANDS ? lx : xMajor ? radialLocal : angularLocal);
                int sourceZ = source.getPos().getMinBlockZ()
                        + (mode == Mode.CHUNK_LANDS ? lz : xMajor ? angularLocal : radialLocal);

                long sourceKey = chunkKey(source.getPos().x, source.getPos().z);
                Map<Long, List<BlockPos>> entitiesByColumn = blockEntitiesByTemplate.get(sourceKey);
                if (entitiesByColumn == null) {
                    entitiesByColumn = blockEntitiesByColumn(source);
                    blockEntitiesByTemplate.put(sourceKey, entitiesByColumn);
                }
                long columnKey = chunkKey(sourceX - source.getPos().getMinBlockX(),
                        sourceZ - source.getPos().getMinBlockZ());
                for (BlockPos sourcePos : entitiesByColumn.getOrDefault(columnKey, List.of())) {
                    BlockPos targetPos = new BlockPos(x, sourcePos.getY(), z);
                    BlockState state = target.getBlockState(targetPos);
                    BlockState sourceState = source.getBlockState(sourcePos);
                    if (mode == Mode.DECAYING_LANDS && sourceState.is(Blocks.SPAWNER)) {
                        placeDungeonChest(level, target, targetPos, seed, sourcePos);
                        continue;
                    }
                    if (!state.hasBlockEntity()) continue;
                    BlockEntity sourceEntity = source.getBlockEntity(sourcePos);
                    if (sourceEntity == null) continue;
                    CompoundTag tag = sourceEntity.saveWithFullMetadata(level.registryAccess());
                    tag.putInt("x", x);
                    tag.putInt("y", targetPos.getY());
                    tag.putInt("z", z);
                    if (tag.contains("LootTable")) {
                        tag.putLong("LootTableSeed", mix(seed, sourcePos.getX(), sourcePos.getZ(), sourcePos.getY()));
                    }
                    BlockEntity copy = BlockEntity.loadStatic(targetPos, state, tag, level.registryAccess());
                    if (copy != null) target.setBlockEntity(copy);
                }
            }
        }
    }

    private static Map<Long, List<BlockPos>> blockEntitiesByColumn(LevelChunk chunk) {
        Map<Long, List<BlockPos>> entitiesByColumn = new HashMap<>();
        int minX = chunk.getPos().getMinBlockX();
        int minZ = chunk.getPos().getMinBlockZ();
        for (BlockPos pos : chunk.getBlockEntitiesPos()) {
            long key = chunkKey(pos.getX() - minX, pos.getZ() - minZ);
            entitiesByColumn.computeIfAbsent(key, ignored -> new ArrayList<>()).add(pos);
        }
        return entitiesByColumn;
    }

    private static void placeDungeonChest(ServerLevel level, LevelChunk target, BlockPos spawner,
                                          long seed, BlockPos sourceSpawner) {
        int firstDirection = (int) Long.remainderUnsigned(
                mix(seed, sourceSpawner.getX(), sourceSpawner.getZ(), sourceSpawner.getY()), 4L);
        for (int i = 0; i < 4; i++) {
            Direction direction = Direction.from2DDataValue((firstDirection + i) & 3);
            BlockPos chestPos = spawner.relative(direction);
            if ((chestPos.getX() >> 4) != target.getPos().x
                    || (chestPos.getZ() >> 4) != target.getPos().z) continue;
            if (!target.getBlockState(chestPos).isAir()
                    || !target.getBlockState(chestPos.below()).isSolid()) continue;
            BlockState chestState = Blocks.CHEST.defaultBlockState();
            target.setBlockState(chestPos, chestState, 0);
            BlockEntity chest = target.getBlockEntity(chestPos);
            if (chest == null) continue;
            CompoundTag tag = chest.saveWithFullMetadata(level.registryAccess());
            tag.putString("LootTable", "minecraft:chests/simple_dungeon");
            tag.putLong("LootTableSeed",
                    mix(seed, sourceSpawner.getX(), sourceSpawner.getZ(), sourceSpawner.getY()));
            BlockEntity lootChest = BlockEntity.loadStatic(chestPos, chestState, tag, level.registryAccess());
            if (lootChest != null) target.setBlockEntity(lootChest);
            return;
        }
    }

    private static BlockState[] cherryTreeBlocks(long seed, int minX, int minZ) {
        BlockState[] blocks = new BlockState[256 * FarlandsTerrain.HEIGHT];
        BlockState leaves = Blocks.CHERRY_LEAVES.defaultBlockState().setValue(LeavesBlock.PERSISTENT, true);
        int spacing = 9;
        int firstTileX = Math.floorDiv(minX - spacing, spacing);
        int lastTileX = Math.floorDiv(minX + 15 + spacing, spacing);
        int firstTileZ = Math.floorDiv(minZ - spacing, spacing);
        int lastTileZ = Math.floorDiv(minZ + 15 + spacing, spacing);

        for (int tileX = firstTileX; tileX <= lastTileX; tileX++) {
            for (int tileZ = firstTileZ; tileZ <= lastTileZ; tileZ++) {
                long hash = mix(seed, tileX, tileZ, 0xC4E22L);
                if (Long.remainderUnsigned(hash, 100L) >= 68L) continue;

                int treeX = tileX * spacing + 1 + (int) Long.remainderUnsigned(hash >>> 9, spacing - 2L);
                int treeZ = tileZ * spacing + 1 + (int) Long.remainderUnsigned(hash >>> 19, spacing - 2L);
                int ground = surfaceHeight(seed, Mode.CHERRY_LANDS, treeX, treeZ);
                int trunkHeight = 5 + (int) Long.remainderUnsigned(hash >>> 29, 5L);
                int canopyRadius = 3 + (int) Long.remainderUnsigned(hash >>> 37, 3L);
                int canopyHeight = 3 + (int) Long.remainderUnsigned(hash >>> 43, 3L);
                int canopyBase = ground + trunkHeight - canopyHeight / 2;

                int branchCount = 2 + (int) Long.remainderUnsigned(hash >>> 51, 3L);
                Map<BlockPos, BlockState> branchLogs = new HashMap<>();
                for (int branch = 0; branch < branchCount; branch++) {
                    long branchHash = mix(hash, branch, trunkHeight, 0xB4A6C4L);
                    double angle = (Long.remainderUnsigned(branchHash, 360L) / 180.0D) * Math.PI;
                    Direction.Axis branchAxis = Math.abs(Math.cos(angle)) >= Math.abs(Math.sin(angle))
                            ? Direction.Axis.X : Direction.Axis.Z;
                    BlockState branchState = Blocks.CHERRY_LOG.defaultBlockState()
                            .setValue(RotatedPillarBlock.AXIS, branchAxis);
                    int branchLength = 2 + (int) Long.remainderUnsigned(branchHash >>> 9, 3L);
                    int branchY = ground + trunkHeight - 2
                            - (int) Long.remainderUnsigned(branchHash >>> 17, 3L);
                    for (int step = 1; step <= branchLength; step++) {
                        int branchX = treeX + (int) Math.round(Math.cos(angle) * step);
                        int branchZ = treeZ + (int) Math.round(Math.sin(angle) * step);
                        int branchBlockY = branchY + step / 2;
                        branchLogs.put(new BlockPos(branchX, branchBlockY, branchZ), branchState);
                        if (step == branchLength) {
                            int lobeRadius = 2 + (int) Long.remainderUnsigned(branchHash >>> 23, 2L);
                            for (int dx = -lobeRadius; dx <= lobeRadius; dx++) {
                                for (int dz = -lobeRadius; dz <= lobeRadius; dz++) {
                                    if (dx * dx + dz * dz > lobeRadius * lobeRadius + 1) continue;
                                    setTreeBlock(blocks, minX, minZ, branchX + dx,
                                            branchBlockY + Math.floorDiv(dx + dz, 3), branchZ + dz, leaves);
                                }
                            }
                        }
                    }
                }

                for (int layer = 0; layer <= canopyHeight; layer++) {
                    int radius = Math.max(1, canopyRadius - Math.abs(layer - canopyHeight / 2));
                    for (int dx = -radius; dx <= radius; dx++) {
                        for (int dz = -radius; dz <= radius; dz++) {
                            if (dx * dx + dz * dz > radius * radius + 2) continue;
                            long leafHash = mix(hash, dx, dz, layer);
                            if (Math.abs(dx) == radius && Math.abs(dz) == radius
                                    && Long.remainderUnsigned(leafHash, 3L) == 0L) continue;
                            setTreeBlock(blocks, minX, minZ, treeX + dx,
                                    canopyBase + layer, treeZ + dz, leaves);
                        }
                    }
                }
                for (int dy = 1; dy < trunkHeight; dy++) {
                    setTreeBlock(blocks, minX, minZ, treeX, ground + dy, treeZ,
                            Blocks.CHERRY_LOG.defaultBlockState());
                }
                for (Map.Entry<BlockPos, BlockState> branchLog : branchLogs.entrySet()) {
                    BlockPos pos = branchLog.getKey();
                    setTreeBlock(blocks, minX, minZ, pos.getX(), pos.getY(), pos.getZ(), branchLog.getValue());
                }
            }
        }

        for (int lx = 0; lx < 16; lx++) {
            for (int lz = 0; lz < 16; lz++) {
                int x = minX + lx;
                int z = minZ + lz;
                int y = surfaceHeight(seed, Mode.CHERRY_LANDS, x, z);
                if (y + 1 > TOP || blocks[FarlandsTerrain.index(lx, lz, y + 1)] != null) continue;
                double patch = cellRandom(Math.floorDiv(x, 6), 0, Math.floorDiv(z, 6), seed ^ 0x6A55L);
                double density = cellRandom(x, 1, z, seed ^ 0xF10A3L);
                if (density > 0.32D + patch * 0.22D) continue;
                BlockState vegetation = Blocks.PINK_PETALS.defaultBlockState();
                blocks[FarlandsTerrain.index(lx, lz, y + 1)] = vegetation;
            }
        }
        return blocks;
    }

    private static void setTreeBlock(BlockState[] blocks, int minX, int minZ,
                                     int x, int y, int z, BlockState state) {
        int lx = x - minX;
        int lz = z - minZ;
        if (lx < 0 || lx >= 16 || lz < 0 || lz >= 16 || y < BOTTOM || y > TOP) return;
        blocks[FarlandsTerrain.index(lx, lz, y)] = state;
    }

    private static double smoothNoise(long seed, int x, int z, int scale, long salt) {
        int gx = Math.floorDiv(x, scale);
        int gz = Math.floorDiv(z, scale);
        double tx = smooth(Math.floorMod(x, scale) / (double) scale);
        double tz = smooth(Math.floorMod(z, scale) / (double) scale);
        double a = lerp(tx, randomValue(seed, gx, gz, salt), randomValue(seed, gx + 1, gz, salt));
        double b = lerp(tx, randomValue(seed, gx, gz + 1, salt), randomValue(seed, gx + 1, gz + 1, salt));
        return lerp(tz, a, b);
    }

    private static double randomValue(long seed, long x, long z, long salt) {
        long value = mix(seed, x, z, salt);
        return ((value >>> 11) * 0x1.0p-53D) * 2.0D - 1.0D;
    }

    private static double smooth(double value) {
        return value * value * (3.0D - 2.0D * value);
    }

    private static double lerp(double t, double a, double b) {
        return a + t * (b - a);
    }

    private static long mix(long seed, long x, long z, long salt) {
        long value = seed ^ (x * 341873128712L) ^ (z * 132897987541L) ^ (salt * 0x9E3779B97F4A7C15L);
        value ^= value >>> 33;
        value *= 0xff51afd7ed558ccdL;
        value ^= value >>> 33;
        value *= 0xc4ceb9fe1a85ec53L;
        return value ^ (value >>> 33);
    }

    private static List<BoundingBox> structureBoxes(ServerLevel level, ChunkPos cp, int minX, int minZ) {
        List<BoundingBox> boxes = new ArrayList<>();
        for (StructureStart start : level.structureManager().startsForStructure(cp, structure -> true)) {
            if (!start.isValid()) continue;
            for (StructurePiece piece : start.getPieces()) {
                BoundingBox box = piece.getBoundingBox();
                if (box.intersects(minX, minZ, minX + 15, minZ + 15)) boxes.add(box);
            }
        }
        return boxes;
    }

    private static BlockState terrainBlock(byte[] terrain, int lx, int lz, int y) {
        if (terrain == null || y < FarlandsTerrain.BOTTOM || y > FarlandsTerrain.TOP) return AIR;
        return FarlandsTerrain.state(terrain[FarlandsTerrain.index(lx, lz, y)]);
    }

    /** Deterministic pseudo-random number in [0, 1) for a cell, so the same world always looks the same. */
    private static double cellRandom(long a, long b, long c, long salt) {
        long h = a * 341873128712L + b * 132897987541L + c * 42317861L + salt * 0x9E3779B97F4A7C15L;
        h ^= h >>> 33;
        h *= 0xff51afd7ed558ccdL;
        h ^= h >>> 33;
        h *= 0xc4ceb9fe1a85ec53L;
        h ^= h >>> 33;
        return (h & 0xFFFFFFL) / (double) 0x1000000L;
    }

}
