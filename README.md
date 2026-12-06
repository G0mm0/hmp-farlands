# Farlands (Fabric 1.21.11)

Vanilla world up to 12,550,820 blocks (x or z). Beyond that, on all four sides:

| Distance past the line | What is there |
|---|---|
| 0 - 12,400 | plain Farlands |
| 12,400 - 12,600 | void gap |
| 12,600 - 14,100 | snowy Spikelands |
| 14,100 - 14,900 | Cherry Lands: grass over dirt over stone |
| 14,900 - 15,700 | Grasshills |
| 15,700 - 16,500 | Sandhills: sand over sandstone |
| 16,500 - 18,500 | Sand Lands: Farlands terrain in sand, sandstone and stone |
| 18,500 - 19,300 | naturally generated overworld chunks, including biome and structure variety |
| 19,300 - 20,900 | repeating stone pattern that decays into the void |
| 20,900 - 21,100 | floating Waterlands |
| 21,100 - 21,600 | sparse Gridlands |
| beyond | void |

Spikes have 16-block bases with centers about 80 blocks apart. The 200-block Waterlands width is
used because no width was specified. Water is placed at Y=-44, 20 blocks above the minimum build
height, with no bedrock beneath it. The initial Farlands edge is eroded over its first 128 blocks
to avoid a straight wall. Tuff blobs are not generated.
Only chunks generated after installing the mod are changed. Zone sizes and heights are constants at
the top of `FarlandsMod.java`.

Build: JDK 21, `gradle build`, jar in `build/libs/farlands-1.0.0.jar`, or push to GitHub and use the
included workflow. Test with `/tp @s 12551000 300 0` in creative.
