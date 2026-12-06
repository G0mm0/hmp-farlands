package dev.hmp.farlands;

import java.util.ArrayList;
import java.util.EnumSet;

import net.fabricmc.api.ModInitializer;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerChunkEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.level.levelgen.Heightmap;

/**
 * Farlands
 *
 * Inside 12,550,820 blocks (on both x and z) the overworld is completely vanilla. Beyond that line,
 * on all four sides, newly generated chunks are rewritten column by column. The distance d is
 * counted outward from that line (square rings, so the corners match the sides):
 *
 *   d      0 - 12,400   plain Farlands
 *   d 12,400 - 12,600   void gap
 *   d 12,600 - 14,100   snowy Spikelands
 *   d 14,100 - 14,900   Cherry Lands
 *   d 14,900 - 15,700   Grasshills
 *   d 15,700 - 16,500   Sandhills
 *   d 16,500 - 18,500   Sand Lands
 *   d 18,500 - 19,300   naturally generated overworld chunks
 *   d 19,300 - 20,900   decaying repeating pattern
 *   d 20,900 - 21,100   floating Waterlands
 *   d 21,100 - 21,600   Gridlands
 *   d        > 21,600   void
 *
 * The "Farlands" terrain is the old terrain noise breaking down past 12,550,820 blocks (see
 * FarlandsTerrain): tall stretched walls and curtains of stone from y=-64 up to about y=255.
 * The initial edge is eroded to avoid a straight start wall.
 * Each chunk is rewritten exactly once. A hidden marker block (structure void, which is invisible and has
 * no collision) is placed at the very top of the chunk, y=319, to remember that. After that the chunk
 * is never touched again, so builds, holes and schematics in the Farlands stay.
 */
public class FarlandsMod implements ModInitializer {
    // ---- tweak these -----------------------------------------------------------------------
    static final int EDGE = 12_550_820;     // where the Farlands start (x or z)
    static final int PLAIN = 12_400;        // plain stone Farlands
    static final int GAP = 200;             // void gap
    static final int SPIKELANDS = 1_500;
    static final int CHERRY_LANDS = 800;
    static final int GRASSHILLS = 800;
    static final int SANDHILLS = 800;
    static final int SAND_LANDS = 2_000;
    static final int CHUNK_LANDS = 800;
    static final int DECAYING_LANDS = 1_600;
    static final int WATER_LANDS = 200;     // use the existing gap width; no horizontal width was specified
    static final int GRID_LANDS = 500;
    static final int TOP = 256;             // highest solid block
    static final int BOTTOM = -64;          // lowest solid block
    static final int WATER_LEVEL = BOTTOM + 20;
    private static final int SPIKE_SPACING = 80;
    private static final double SPIKE_RADIUS = 8.0D;
    // -----------------------------------------------------------------------------------------

    /** The first blocks of the Farlands are eroded, so the start is a ragged edge instead of a flat wall. */
    static final int RAGGED = 128;

    private static final int END_PLAIN = PLAIN;
    private static final int END_GAP = END_PLAIN + GAP;
    private static final int END_SPIKELANDS = END_GAP + SPIKELANDS;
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
        VANILLA, VOID, FARLANDS, SPIKELANDS, CHERRY_LANDS, GRASSHILLS, SANDHILLS,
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

        byte[] terrain = null;
        boolean changed = false;
        for (int lx = 0; lx < 16; lx++) {
            for (int lz = 0; lz < 16; lz++) {
                int x = minX + lx;
                int z = minZ + lz;
                Mode mode = modeAt(x, z);
                if (mode == Mode.VANILLA) continue;
                int d = Math.max(Math.abs(x), Math.abs(z)) - EDGE;
                if ((mode == Mode.FARLANDS || mode == Mode.SAND_LANDS) && terrain == null) {
                    terrain = terrainFor(level, minX >> 4, minZ >> 4);
                }
                int surface = surfaceHeight(level.getSeed(), mode, x, z);
                int[] sandDepths = mode == Mode.SAND_LANDS ? surfaceDepths(terrain, lx, lz) : null;

                for (int si = 0; si < chunk.getSectionsCount(); si++) {
                    LevelChunkSection section = chunk.getSection(si);
                    int baseY = chunk.getSectionYFromSectionIndex(si) << 4;
                    for (int ly = 0; ly < 16; ly++) {
                        int y = baseY + ly;
                        BlockState current = section.getBlockState(lx, ly, lz);
                        BlockState want = wanted(mode, terrain, sandDepths, surface, current,
                                lx, lz, x, y, z, d, level.getSeed());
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
    private static BlockState wanted(Mode mode, byte[] terrain, int[] sandDepths, int surface,
                                     BlockState current, int lx, int lz, int x, int y, int z,
                                     int d, long seed) {
        switch (mode) {
            case VOID:
                return AIR;
            case FARLANDS:
                if (isRagged(x, y, z)) return AIR;
                return terrainBlock(terrain, lx, lz, y);
            case SPIKELANDS:
                return layeredTerrain(y, surface, Blocks.STONE.defaultBlockState(),
                        Blocks.SNOW_BLOCK.defaultBlockState(), 1, Blocks.SNOW_BLOCK.defaultBlockState());
            case CHERRY_LANDS:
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
                int repeatedDistance = Math.floorMod(d - END_CHUNK_LANDS, 16);
                double density = 0.72D * (1.0D - decayProgress);
                return y >= BOTTOM && y <= TOP
                        && cellRandom(repeatedDistance >> 1, y >> 1,
                                (Math.abs(x) >= Math.abs(z) ? z : x) >> 1, seed ^ 0x5EEDL) < density
                        ? Blocks.STONE.defaultBlockState() : AIR;
            }
            case WATER_LANDS:
                return y == WATER_LEVEL ? Blocks.WATER.defaultBlockState() : AIR;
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
        if (mode != Mode.SPIKELANDS && mode != Mode.CHERRY_LANDS
                && mode != Mode.GRASSHILLS && mode != Mode.SANDHILLS) return 64;
        if (mode == Mode.SPIKELANDS) {
            int base = 65 + (int) Math.round(smoothNoise(seed, x, z, 48, 101L) * 7.0D);
            int spacing = SPIKE_SPACING;
            int tileX = Math.floorDiv(x, spacing);
            int tileZ = Math.floorDiv(z, spacing);
            double peak = 0.0D;
            for (int dx = -1; dx <= 1; dx++) {
                for (int dz = -1; dz <= 1; dz++) {
                    long h = mix(seed, tileX + dx, tileZ + dz, 313L);
                    int peakX = (tileX + dx) * spacing + 32 + (int) Long.remainderUnsigned(h, 17L);
                    int peakZ = (tileZ + dz) * spacing + 32 + (int) Long.remainderUnsigned(h >>> 7, 17L);
                    double distance = Math.sqrt((x - peakX) * (double) (x - peakX)
                            + (z - peakZ) * (double) (z - peakZ));
                    if (distance < SPIKE_RADIUS) {
                        peak = Math.max(peak, 112.0D * (1.0D - distance / SPIKE_RADIUS));
                    }
                }
            }
            return base + (int) Math.round(peak);
        }
        double hills = smoothNoise(seed, x, z, 96, 911L) * 14.0D
                + smoothNoise(seed, x, z, 28, 173L) * 5.0D;
        if (mode == Mode.CHERRY_LANDS) return 68 + (int) Math.round(hills);
        if (mode == Mode.GRASSHILLS) return 66 + (int) Math.round(hills * 1.35D);
        if (mode == Mode.SANDHILLS) return 65 + (int) Math.round(hills * 1.2D);
        return 64;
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

    /** Erodes the first RAGGED blocks of the Farlands: strong at the very edge, fading to nothing. */
    private static boolean isRagged(int x, int y, int z) {
        int d = Math.max(Math.abs(x), Math.abs(z)) - EDGE;
        if (d >= RAGGED) return false;
        double chance = 0.6D * (1.0D - d / (double) RAGGED);
        return cellRandom(Math.floorDiv(x, 3), Math.floorDiv(y, 3), Math.floorDiv(z, 3), 31337L) < chance;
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
