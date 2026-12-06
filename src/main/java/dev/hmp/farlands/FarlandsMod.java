package dev.hmp.farlands;

import java.util.ArrayList;
import java.util.EnumSet;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.LeavesBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.structure.BoundingBox;
import net.minecraft.world.level.levelgen.structure.StructurePiece;
import net.minecraft.world.level.levelgen.structure.StructureStart;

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
 *   d 13,400 - 14,900   snowy Spikelands
 *   d 14,900 - 15,700   Cherry Lands
 *   d 15,700 - 16,500   Grasshills
 *   d 16,500 - 17,300   Sandhills
 *   d 17,300 - 19,300   Sand Lands
 *   d 19,300 - 20,100   naturally generated overworld chunks
 *   d 20,100 - 21,700   repeating overworld chunks that decay
 *   d 21,700 - 22,700   floating Waterlands
 *   d 22,700 - 23,200   Gridlands
 *   d        > 23,200   void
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
    static final int SPIKELANDS = 1_500;
    static final int CHERRY_LANDS = 800;
    static final int GRASSHILLS = 800;
    static final int SANDHILLS = 800;
    static final int SAND_LANDS = 2_000;
    static final int CHUNK_LANDS = 800;
    static final int DECAYING_LANDS = 1_600;
    static final int WATER_LANDS = 1_000;
    static final int GRID_LANDS = 500;
    static final int TOP = 256;             // highest solid block
    static final int BOTTOM = -64;          // lowest solid block
    static final int WATER_LEVEL = BOTTOM + 20;
    private static final int SPIKE_SPACING = 80;
    private static final int SPIKE_HEIGHT = 180;
    private static final int SPIKE_MIN_WIDTH = 3;
    private static final int SPIKE_MAX_WIDTH = 6;
    private static final int WATER_DEPTH = 20;
    // -----------------------------------------------------------------------------------------

    private static final int END_PLAIN = PLAIN;
    private static final int END_GAP = END_PLAIN + GAP;
    private static final int END_STRUCTURE_LANDS = END_GAP + STRUCTURE_LANDS;
    private static final int END_SPIKELANDS = END_STRUCTURE_LANDS + SPIKELANDS;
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

    private enum Mode {
        VANILLA, VOID, FARLANDS, STRUCTURE_FARLANDS, SPIKELANDS, CHERRY_LANDS, GRASSHILLS, SANDHILLS,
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
    }

    // ---- zones -----------------------------------------------------------------------------

    private static Mode modeAt(int x, int z) {
        int d = Math.max(Math.abs(x), Math.abs(z)) - EDGE;
        if (d < 0) return Mode.VANILLA;
        if (d < END_PLAIN) return Mode.FARLANDS;
        if (d < END_GAP) return Mode.VOID;
        if (d < END_STRUCTURE_LANDS) return Mode.STRUCTURE_FARLANDS;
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
        ChunkPos cp = chunk.getPos();
        int minX = cp.getMinBlockX();
        int minZ = cp.getMinBlockZ();

        // Chunks completely inside the vanilla world are left alone.
        int far = Math.max(Math.max(Math.abs(minX), Math.abs(minX + 15)), Math.max(Math.abs(minZ), Math.abs(minZ + 15)));
        if (far < EDGE) return;

        // Already processed once? Then leave the chunk alone, so player changes are kept.
        BlockPos marker = new BlockPos(minX, 319, minZ);
        if (chunk.getBlockState(marker).is(Blocks.STRUCTURE_VOID)) return;
        // A chunk that players have already spent time in (from an older version of this mod) is adopted
        // as it is, with its builds and holes, instead of being rewritten again.
        if (chunk.getInhabitedTime() > 0L) {
            chunk.setBlockState(marker, MARKER, 0);
            return;
        }

        boolean hasStructureLands = false;
        boolean hasCherryLands = false;
        for (int lx = 0; lx < 16 && !(hasStructureLands && hasCherryLands); lx++) {
            for (int lz = 0; lz < 16; lz++) {
                Mode mode = modeAt(minX + lx, minZ + lz);
                hasStructureLands |= mode == Mode.STRUCTURE_FARLANDS;
                hasCherryLands |= mode == Mode.CHERRY_LANDS;
            }
        }
        List<BoundingBox> boxes = hasStructureLands ? structureBoxes(level, cp, minX, minZ) : null;
        BlockState[] cherryTrees = hasCherryLands ? cherryTreeBlocks(level.getSeed(), minX, minZ) : null;
        Map<Long, LevelChunk> decayTemplates = new HashMap<>();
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
                boolean xMajor = Math.abs(x) >= Math.abs(z);
                int minorCoordinate = xMajor ? z : x;
                int radialLocal = Math.floorMod(d - END_CHUNK_LANDS, 16);
                int angularLocal = Math.floorMod(minorCoordinate, 16);
                long radialBand = Math.floorDiv((long) d - END_CHUNK_LANDS, 16L);
                // Reuse an Overworld template for each angular chunk and repeat it outward.
                LevelChunk decayTemplate = mode == Mode.DECAYING_LANDS
                        ? decayTemplate(level, level.getSeed(), minorCoordinate, decayTemplates) : null;
                int templateX = decayTemplate == null ? 0
                        : decayTemplate.getPos().getMinBlockX() + (xMajor ? radialLocal : angularLocal);
                int templateZ = decayTemplate == null ? 0
                        : decayTemplate.getPos().getMinBlockZ() + (xMajor ? angularLocal : radialLocal);
                BlockPos.MutableBlockPos decayPosition = decayTemplate == null
                        ? null : new BlockPos.MutableBlockPos(templateX, BOTTOM, templateZ);

                for (int si = 0; si < chunk.getSectionsCount(); si++) {
                    LevelChunkSection section = chunk.getSection(si);
                    int baseY = chunk.getSectionYFromSectionIndex(si) << 4;
                    for (int ly = 0; ly < 16; ly++) {
                        int y = baseY + ly;
                        BlockState current = section.getBlockState(lx, ly, lz);
                        BlockState tree = cherryTrees == null || y < BOTTOM || y > TOP
                                ? null : cherryTrees[FarlandsTerrain.index(lx, lz, y)];
                        if (decayPosition != null) decayPosition.set(templateX, y, templateZ);
                        BlockState want = wanted(mode, boxes, terrain, sandDepths, decayTemplate, decayPosition,
                                tree, surface, current, lx, lz, x, y, z, d, radialBand,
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

        // Remember that this chunk is done. Placing a block through the normal method also flags the
        // chunk as unsaved, so everything above is written to disk.
        chunk.setBlockState(marker, MARKER, 0);
    }

    /** Returns the block that should be at x,y,z, or null to keep the vanilla block. */
    private static BlockState wanted(Mode mode, List<BoundingBox> boxes, byte[] terrain, int[] sandDepths,
                                     LevelChunk decayTemplate, BlockPos decayPosition, BlockState tree,
                                     int surface, BlockState current, int lx, int lz, int x, int y, int z,
                                     int d, long radialBand, int radialLocal, int angularLocal, long seed) {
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
                            return null;
                        }
                    }
                }
                return terrainBlock(terrain, lx, lz, y);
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
                return current.is(Blocks.TUFF) ? Blocks.STONE.defaultBlockState() : null;
            case DECAYING_LANDS: {
                double decayProgress = (d - END_CHUNK_LANDS) / (double) DECAYING_LANDS;
                if (y < BOTTOM || y > TOP) return AIR;
                BlockState source = decayTemplate.getBlockState(decayPosition);
                double density = 1.0D - decayProgress;
                // Use a different mask for each repeated band so the terrain thins gradually.
                long decaySalt = seed ^ (radialBand * 0x5EEDL);
                if (source.isAir()
                        || cellRandom(radialLocal, y, angularLocal, decaySalt) >= density) return AIR;
                return source.is(Blocks.TUFF) ? Blocks.STONE.defaultBlockState() : source;
            }
            case WATER_LANDS:
                return y >= WATER_LEVEL && y < WATER_LEVEL + WATER_DEPTH
                        ? Blocks.WATER.defaultBlockState() : AIR;
            case GRID_LANDS: {
                double gridProgress = (d - END_WATER_LANDS) / (double) GRID_LANDS;
                int gx = Math.floorDiv(x, 4);
                int gy = Math.floorDiv(y, 4);
                int gz = Math.floorDiv(z, 4);
                return y >= BOTTOM && y <= TOP
                        && Math.floorMod(x, 4) == 0 && Math.floorMod(y, 4) == 0
                        && Math.floorMod(z, 4) == 0
                        && cellRandom(gx, gy, gz, seed ^ 0x6A1DL) < 0.85D * (1.0D - gridProgress)
                        ? Blocks.STONE.defaultBlockState() : AIR;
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
            return base + (int) Math.round(peak);
        }
        if (mode == Mode.CHERRY_LANDS) {
            double terraces = smoothNoise(seed, x, z, 112, 911L) * 30.0D
                    + smoothNoise(seed, x, z, 40, 173L) * 10.0D;
            return 68 + Math.floorDiv((int) Math.round(terraces), 3) * 3;
        }
        if (mode == Mode.GRASSHILLS) {
            return 66 + (int) Math.round(smoothNoise(seed, x, z, 160, 911L) * 48.0D
                    + smoothNoise(seed, x, z, 48, 173L) * 18.0D);
        }
        if (mode == Mode.SANDHILLS) {
            return 65 + (int) Math.round(smoothNoise(seed, x, z, 128, 911L) * 40.0D
                    + smoothNoise(seed, x, z, 40, 173L) * 15.0D);
        }
        return 64;
    }

    private static LevelChunk decayTemplate(ServerLevel level, long seed, int minorCoordinate,
                                            Map<Long, LevelChunk> templates) {
        long angularBand = Math.floorDiv((long) minorCoordinate, 16L);
        return templates.computeIfAbsent(angularBand, band -> {
            long hash = mix(seed, band, 0xD3CA7L, 0x71A1L);
            int sourceChunkX = (int) Long.remainderUnsigned(hash, 125_001L) - 62_500;
            int sourceChunkZ = (int) Long.remainderUnsigned(hash >>> 11, 125_001L) - 62_500;
            return level.getChunk(sourceChunkX, sourceChunkZ);
        });
    }

    private static BlockState[] cherryTreeBlocks(long seed, int minX, int minZ) {
        BlockState[] blocks = new BlockState[256 * FarlandsTerrain.HEIGHT];
        BlockState leaves = Blocks.CHERRY_LEAVES.defaultBlockState().setValue(LeavesBlock.PERSISTENT, true);
        int firstTileX = Math.floorDiv(minX - 24, 24);
        int lastTileX = Math.floorDiv(minX + 39, 24);
        int firstTileZ = Math.floorDiv(minZ - 24, 24);
        int lastTileZ = Math.floorDiv(minZ + 39, 24);

        for (int tileX = firstTileX; tileX <= lastTileX; tileX++) {
            for (int tileZ = firstTileZ; tileZ <= lastTileZ; tileZ++) {
                long hash = mix(seed, tileX, tileZ, 0xC4E22L);
                if (Long.remainderUnsigned(hash, 100L) >= 45L) continue;

                int treeX = tileX * 24 + 2 + (int) Long.remainderUnsigned(hash >>> 9, 20L);
                int treeZ = tileZ * 24 + 2 + (int) Long.remainderUnsigned(hash >>> 19, 20L);
                int ground = surfaceHeight(seed, Mode.CHERRY_LANDS, treeX, treeZ);
                int trunkHeight = 5 + (int) Long.remainderUnsigned(hash >>> 29, 3L);

                for (int layer = 0; layer < 3; layer++) {
                    int radius = layer == 2 ? 1 : 2;
                    int leafY = ground + trunkHeight - 2 + layer;
                    for (int dx = -radius; dx <= radius; dx++) {
                        for (int dz = -radius; dz <= radius; dz++) {
                            if (dx * dx + dz * dz > radius * radius + 1) continue;
                            setTreeBlock(blocks, minX, minZ, treeX + dx, leafY, treeZ + dz, leaves);
                        }
                    }
                }
                for (int dy = 1; dy < trunkHeight; dy++) {
                    setTreeBlock(blocks, minX, minZ, treeX, ground + dy, treeZ,
                            Blocks.CHERRY_LOG.defaultBlockState());
                }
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
