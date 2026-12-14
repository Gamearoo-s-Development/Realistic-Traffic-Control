# Realistic Traffic Control 5.0.0 — NeoForge 1.21.1

First official Minecraft 1.21.1 NeoForge release.

## ⚠️ Important — Existing Worlds

Existing border and island shunts must be replaced and reconnected for Create railroad crossings to function correctly.

1. Break your existing border and island shunts.
2. Right-click the Create track with the shunt item while facing the appropriate direction.
3. Place the shunt near the track.
4. Use the Crossing Relay Tuner to select the relay box, followed by the shunt.
5. Repeat for each border and island shunt.

If you receive a **"No track found nearby"** warning, replace the shunt, making sure to right-click the track first.

## Added

### RTC-400 Signal Mimic Controller

- Allows RTC traffic lights to automatically match the red, yellow, and green lights of a Create train signal.
- Attaches directly to the side of a Create train signal.
- Supports one traffic-light frame per controller.
- Includes indicator lights for controller and connection status.
- Requires no redstone wiring or additional configuration.

**Setup**

1. Right-click the side of a Create train signal with the RTC-400.
2. Using the Crossing Relay Tuner, select the RTC-400 followed by a traffic-light frame.
3. Select the same frame again to disconnect it.

## Changed

### Create Railroad Crossings

- Overhauled border and island shunts to improve train detection and crossing reliability.
- Trains now slow down approximately 36 blocks before reaching a crossing.
- Trains stop approximately 2 blocks before entering the crossing if the gates are still closing.
- Trains automatically resume their speed once the gates are fully closed.
- Crossings remain active until trains have completely cleared them.
- Limited railroad crossing bell sounds to a range of 20 blocks.

## Fixed

- Fixed crossings incorrectly reactivating after a train has passed.
- Fixed crossings remaining active when trains are stopped at nearby stations.
- Fixed railroad crossing blocks being unable to be placed independently.
- Fixed railroad crossing blocks rotating with the rest of the pole when using a screwdriver.

## Known Issues

- Immersive Railroading integration is not fully functional. Train detection and crossing behavior may be unreliable.
- Some worlds and servers may experience longer startup times after installing or updating RTC.
