# Changelog

## Version 5.0.0

Official NeoForge 1.21.1 release.

**Note:** Border and island shunts were rewritten for Create. Re-pair / repair existing border and island shunts with the crossing relay tuner after updating, or they may not detect trains correctly.

### Fixed
- Create crossing shunts: approach crawl/stop before the island, release past the reverse island, no false re-arm from a train leaving the opposite border, station dwell silence, and speed restore after the gates close
- Crossing bells limited to 20 blocks
- Railroad crossing blocks place and screwdriver-rotate on their own, separate from the pole stack
