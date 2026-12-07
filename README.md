# Farlands (Fabric 1.21.11)

Vanilla world up to 12,550,820 blocks (x or z). Beyond that, on all four sides:

| Distance past the line | What is there |
|---|---|
| 0 - 12,400 | plain Farlands |
| 12,400 - 12,600 | void gap |
| 12,600 - 13,400 | Farlands with vanilla structures |
| 13,400 - 14,400 | Floating Lands: frequent, irregular layered islands with generated vegetation and structures |
| 14,400 - 15,900 | snowy Spikelands |
| 15,900 - 16,700 | Cherry Lands: stepped grass and dirt terrain with cherry trees |
| 16,700 - 17,500 | narrow Grasshills ridges |
| 17,500 - 18,300 | narrow Sandhills ridges: sand over sandstone |
| 18,300 - 20,300 | Sand Lands: Farlands terrain in sand, sandstone and stone |
| 20,300 - 21,100 | independently randomized Overworld chunk templates |
| 21,100 - 24,300 | Overworld chunks repeated outward and gradually decayed |
| 24,300 - 25,300 | floating Waterlands |
| 25,300 - 25,800 | grass-block Gridlands |
| beyond | void |

Spikes are 8-14 blocks wide, spaced about 32 blocks apart, and reach up to 250 blocks above the
snowy ground. Cherry Lands have varied branching cherry trees, with 25% fewer trees than before,
and naturally scattered Pink Petals over 3-block terraces. Grasshills and Sandhills use frequent,
long ridges with narrow, symmetric sides. Floating Lands cut frequent, elevated, irregular islands
from each chunk's naturally generated Overworld biome terrain, retaining its trees and layered
surface; islands vary in height and thickness, and some connect. Naturally generated structures
and unopened vanilla loot containers are preserved.
Each Chunk Lands chunk uses its own deterministic random Overworld template. Decaying Lands repeat
one template from nearby Chunk Lands and gradually remove blocks over 3,200 blocks. Template chunks
are requested asynchronously with bounded requests, and block rewrites are applied incrementally
over server ticks; if overloaded, chunks fall back to their local generated terrain rather than
blocking the server on a remote chunk load. Player edits during a pending rewrite are preserved.
Containers and structure block entities are copied with deterministic loot seeds, and dungeon
spawners get a repeating-loot chest nearby. Trial spawners and vaults retain their original
structure blocks and appearance but cannot detect nearby players; mob spawners retain their
appearance but have spawning disabled, while chest loot tables remain intact.
Base-copy jobs also request chunks asynchronously and process at most one copied chunk per second.
Natural mob spawning is suppressed in the generated Farlands by using the no-spawn void biome.
Waterlands are 1,000 blocks wide, with 20 water layers from Y=-44 to Y=-25 and no bedrock
underneath. The initial Farlands edge has no erosion. Tuff blobs are not generated.

Generated chunks are marked after the initial rewrite so subsequent loads preserve player edits.
Editing a copied base locks it against future base refreshes. Only chunks generated after installing
the mod are changed. Zone sizes and heights are constants at the top of `FarlandsMod.java`.

Build: JDK 21, `gradle build`, jar in `build/libs/farlands-1.0.0.jar`, or push to GitHub and use the
included workflow. Test with `/tp @s 12551000 300 0` in creative.
