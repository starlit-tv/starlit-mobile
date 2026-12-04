# Episode skip detection

The player combines supported title and anime timestamp services with chapters from the active media file. Provider coverage varies by episode and edition; a missing timestamp does not imply that an episode has no opening or ending.

- Use the media duration when querying duration-aware services and reject incompatible results.
- Keep alternative provider candidates until file-specific validation. Valid embedded chapters take precedence.
- Cache complete lookups for up to 30 minutes and incomplete results for 30 seconds; failed lookups are not cached. Transient request failures receive one bounded retry.
- Resolve anime identifiers and episode numbering before requesting timestamps. Ambiguous season mappings are not guessed.
- Publish provider candidates independently, but wait for the lookup to settle before automatic provider-based skips.
- Resolve an open-ended credit marker only when the release duration matches and an explicit preview boundary supplies the end. Never skip an unknown tail. The external-player lookup does not assume a media duration.

For completed episode downloads, the mobile player also attempts local audio matching when an opening or ending is missing. It requires the active profile's completed download and two distinct completed episodes within three episode numbers in the same season, with one unambiguous audio track per file. Android uses the platform media extractor and codec; iOS uses AVFoundation for self-contained MP4, M4V and MOV files and prohibits external media references. Unsupported or incomplete media is ignored.

The detector reads bounded three-minute opening and ending windows, compares spectral fingerprints, and accepts only sufficiently long, dense, unambiguous matches on both references. It trims the inferred boundaries for safety. Learned markers offer manual skip controls only; they cannot override provider or chapter intervals, trigger automatic skipping or advance the episode. Private playback, movies, external audio, remote streaming, and torrent streaming are excluded.

Audio stays on the device. Raw audio is not stored; up to twelve small fingerprint windows are cached in memory for the active server, account, profile and player, and cleared when that scope changes or the player closes. The mobile spectral-v1 fingerprint format differs from the desktop Chromaprint format and is not portable or synchronized. Matching follows the relative-offset and dense-run approach adapted from [Intro Skipper](https://github.com/intro-skipper/intro-skipper) (GPL-3.0-only); source attribution is retained in the matcher.

These rules do not guarantee coverage for every episode, codec, edition, or changed opening/ending.
