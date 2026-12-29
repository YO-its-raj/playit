# Playit Desktop 1.0.8 for Windows x64

**10 of 10 first clicks passed** on this machine. Each run started a new process with an empty profile, a copy of the portable executable in an otherwise empty directory and only the Windows and System32 directories on PATH. The executable imports Windows system libraries. No sign-in, provider configuration or auxiliary media programs were used.

## Live search and playback

The release executable ran its Search view offscreen. Each check used one simulated pointer press and release on a rendered result, then verified that the selected recording stayed current and that the Windows audio output consumed at least ten seconds of decoded samples. The app's volume was set to zero during these tests. No listening assessment was made.

All times are milliseconds. Search time is separate from click latency. A wait of zero means the check clicked as soon as results were laid out. The other runs left the pointer over a result to give prefetching time to work. Result numbers start at one.

| Recording | Result | Source | Search | Wait before click | Click to first samples | Media ID |
|---|---:|---|---:|---:|---:|---|
| Blinding Lights | 1 | YouTube Music (HLS) | 1953 | 1700 | **308** | J7p4bzqLvCw |
| Never Gonna Give You Up | 1 | YouTube Music | 1785 | 0 | **539** | lYBUbBu4W08 |
| Blinding Lights | 3 | YouTube Music (HLS) | 1822 | 5000 | **324** | n38RL-1eUUw |
| Kesariya (From "Brahmastra") | 1 | YouTube Music | 1923 | 4500 | **328** | NJAv_7lHUIU |
| One More Time (Radio Edit) | 1 | YouTube Music (HLS) | 2069 | 0 | **2114** | wU26xVT_vBU |
| Blinding Lights | 1 | YouTube Music | 2542 | 0 | **834** | J7p4bzqLvCw |
| Hello | 1 | YouTube Music | 1915 | 4000 | **345** | Ei8UnOPJX7w |
| Numb | 1 | YouTube Music | 2257 | 0 | **334** | 5qZQEq_C3vc |
| Levitating | 1 | YouTube Music | 2043 | 3500 | **343** | OsfAnsMY21M |
| BIRDS OF A FEATHER | 1 | YouTube Music | 1924 | 3500 | **356** | WKZO-CWeOVA |

## Additional checks

- 161 native and 79 core tests passed, including audio buffering, playlist parsing, title matching and rejection of gated secondary tracks.
- 4 live integration tests passed. They covered real search results, playback session renewal, a public Audius match and an injected HTTP 403 followed by a successful retry from the original byte offset. The last check transferred the entire recording in memory.
- The [Mochy Desktop source](https://github.com/ryukeicii/Mochy-Desktop/tree/99ac5620f19af259f9a724676141013357a0e2b5) uses a native Rust player. Its client definitions were retained. The updated Playit resolver validates direct streams and can switch to an unencrypted audio-only HLS rendition offered by the same provider. It can also look for a matching local or connected library copy and then a public Audius stream.
- The source archive includes build instructions, credits, the GPL license and the PowerShell check used here.

These results cover one Windows environment and the recordings listed above. A provider can reject individual requests, change its catalog or restrict playback by account or region. The timing and availability of a future request cannot be guaranteed.

## SHA-256

~~~text
9525D9CB4E38B77097641ACA36E2C5C94D4580B8B76FB63B33EA7AC7805BB3E5  Playit-Desktop-x64.exe
1774757FC502FA72F5D491D18206161DC4E62AA581C4175CACD2B40BBA867E48  Playit-Desktop-Source.zip
~~~