# Focus sound loops

How the downloadable nature sounds were made. All sources are CC0 recordings from freesound.org.

- `picks.txt`: one line per sound: `name variant freesound-id author start-s length-s highpass-Hz target-LUFS`
- `analyse.py`: finds the steadiest stretch of each candidate (level jumps, low thumps, spectral novelty)
- `make_loop.py`: cuts the stretch and blends the 6 s after it into its start, so the loop has no seam
- `gen_nature.py`: prototype of the generated Wind and Ocean sounds (ported to `FocusSynth`)

Per sound: `make_loop.py <source> out.wav <start> <length> 6 <highpass>`, measure with ffmpeg `ebur128`,
apply the gain to reach the target loudness, `alimiter=limit=0.89`, encode `libopus -b:a 96k`.
Sources are Freesound's HQ previews (OGG). The finished files, `catalog.json` (SHA-256, credits) and the
listening page live outside the repo and are published as a GitHub release for the app to download.
