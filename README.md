# Farlands (Fabric 1.21.11)

Vanilla world up to 12,550,820 blocks (x or z). Beyond that, on all four sides:

| Distance past the line | What is there |
|---|---|
| 0 - 12,400 | plain Farlands |
| 12,400 - 12,600 | void gap |
| 12,600 - 13,400 | Farlands with vanilla structures |
| 13,400 - 14,900 | snowy Spikelands |
| 14,900 - 15,700 | Cherry Lands: stepped grass and dirt terrain with cherry trees |
| 15,700 - 16,500 | taller Grasshills |
| 16,500 - 17,300 | taller Sandhills: sand over sandstone |
| 17,300 - 19,300 | Sand Lands: Farlands terrain in sand, sandstone and stone |
| 19,300 - 20,100 | independently selected Overworld chunks |
| 20,100 - 23,300 | Overworld chunks repeated outward and gradually decayed |
| 23,300 - 24,300 | floating Waterlands |
| 24,300 - 24,800 | grass-block Gridlands |
| beyond | void |

Spikes are 8-14 blocks wide, spaced about 32 blocks apart, and reach up to 250 blocks above the
snowy ground. Cherry Lands have dense, varied cherry trees with branching trunks and clustered
canopies, plus naturally scattered grass and flowers over 3-block terraces. Chunk Lands choose a
different Overworld source chunk independently; Decaying Lands repeat their selected chunks and
gradually remove blocks over 3,200 blocks. Source
containers and structure block entities are copied with deterministic loot seeds, and dungeon
spawners get a repeating-loot chest nearby. Natural mob spawning is suppressed in the generated
Farlands by using the no-spawn void biome; structure spawners continue to work. Waterlands are
1,000 blocks wide, with 20 water layers from Y=-44 to Y=-25 and no bedrock underneath. The initial
Farlands edge has no erosion. Tuff blobs are not generated.

Generated chunks are marked after the initial rewrite so subsequent loads preserve player edits.
Editing a copied base locks it against future base refreshes. Only chunks generated after installing
the mod are changed. Zone sizes and heights are constants at the top of `FarlandsMod.java`.

Build: JDK 21, `gradle build`, jar in `build/libs/farlands-1.0.0.jar`, or push to GitHub and use the
included workflow. Test with `/tp @s 12551000 300 0` in creative.
