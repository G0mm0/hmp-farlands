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
| 19,300 - 20,100 | naturally generated overworld chunks, including biome and structure variety |
| 20,100 - 21,700 | random Overworld chunks repeated outward and gradually decayed |
| 21,700 - 22,700 | floating Waterlands |
| 22,700 - 23,200 | sparse Gridlands |
| beyond | void |

Spikes rise up to 180 blocks above the snowy ground, vary from 3 to 6 blocks wide, and have centers
about 80 blocks apart. Cherry Lands use terraces in 3-block height increments and include cherry
trees; the Grasshills and Sandhills have taller hills. The decaying zone repeats Overworld chunk
templates selected deterministically from the world seed, then removes more blocks as it approaches
Waterlands. Waterlands are 1,000 blocks wide and contain 20 vertical layers of water from Y=-44 to
Y=-25, with no bedrock below. The initial Farlands edge has no erosion. Tuff blobs are not
generated.
Only chunks generated after installing the mod are changed. Zone sizes and heights are constants at
the top of `FarlandsMod.java`.

Build: JDK 21, `gradle build`, jar in `build/libs/farlands-1.0.0.jar`, or push to GitHub and use the
included workflow. Test with `/tp @s 12551000 300 0` in creative.
