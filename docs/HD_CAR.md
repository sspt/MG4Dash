# Optional MG4 Electric studio render

The 3D Car card uses the studio render by default when its asset pack is included in the build. It tints the bodywork and roof using your selected paint. The soft key light stays at the upper left of the screen throughout the rotation. Long-press the card and turn off **Studio render** to use the standard model with your chosen wheels and roof.

The pack is a separate, non-commercial asset. Its 120 transparent WebP frames preserve the detailed geometry while keeping drawing and touch handling in Android's normal view hierarchy. The app code can build on its own and keeps its existing license.

The current pack includes `lamps.json`, which aligns the light effects with each frame. On the car build, the widget reads position lights, daytime running lights, dipped beams and main beams from the vehicle. It uses brake pedal pressure for the stop lights, so it cannot reproduce every activation during regenerative braking.

Drag with two fingers in any direction to rotate the car. A one-finger swipe changes cards. The HD render shows turn indicators and hazard lights from the vehicle's turn signal state. Hazard lights require firmware that reports state 3 on property `0x21409326`. The app animates the flashes locally after reading the state.

## Rebuild or include the pack

Extract m_mg4.glb from the [original Sketchfab download](https://sketchfab.com/3d-models/2025-mg-mg4-glbmgmotorcommx-ee2e3b0e1a7b481cb2c08e6fc6d2ed9e) and use Blender 4.5 from the project root.

```powershell
blender -b --python-exit-code 1 --python scripts/render_hd_car.py -- path/to/m_mg4.glb app/build/hd-car-pack/mg4_hd
.\gradlew.bat :app:assembleEmulatorDebug "-Pmg4HdAssets=app/build/hd-car-pack"
```

For a pre-rendered pack, extract the ZIP and point `mg4HdAssets` to the directory containing `mg4_hd`. Keep the frame files and their attribution together. [Asset attribution and license](../licenses/mg4-hd-ATTRIBUTION.txt)
