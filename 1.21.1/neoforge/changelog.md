**Realistic Traffic Control 5.0.0** — NeoForge 1.21.1
Official NeoForge release. Requires **MC 1.21.1**, **NeoForge**, **Create 6.0.10**.

**NEW: RTC-400 Signal Mimic**
Mounts on a Create train signal and drives one RTC traffic-light frame as a nixie-style mimic (RED / YELLOW / GREEN).
1. Place a Create train signal
2. Right-click a side with the **RTC-400**
3. **Crossing Relay Tuner** → RTC-400 → traffic-light frame (same frame again to unpair)
No GUI / no redstone. Cabinet LEDs show status + paired frame.

**Create crossing shunts (rewritten)**
Border + island shunts rebuilt for Create trains.
- Border arms on approach • Island holds until clear past reverse (~2 blocks)
- Crawl ~36 blocks out • full stop ~2 before island • speed restores after gates close
- Opposite-border leave no longer false-re-arms • station dwell no longer locks crossing

**Old worlds — replace shunts or they won’t detect trains**
1. Break old border/island shunts
2. Place Create-style: click **track** with shunt item first, then place nearby
3. Tuner: relay → each border • relay → island
If you see “no track found nearby”, re-place starting with the track click.

**Also fixed**
• Crossing bells capped at **20 blocks**
• Railroad crossing blocks place / screwdriver-rotate on their own

**Known issues**
• Immersive Railroading is **not** fully working on this build
• First load / update may be slow — give it a minute
