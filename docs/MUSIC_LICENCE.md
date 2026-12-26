# Alarm music

`app/src/main/res/raw/ranz_des_vaches_rossini.ogg` is the sound of an alarm unless the person chooses another one. It is 47.51 seconds long and repeats.

- **Music:** Gioachino Rossini (1792-1868), overture to William Tell, third part. Public domain.
- **Recording:** "Ranz des Vaches", Kevin MacLeod, ISRC USUAN1100676. Licence CC BY 4.0, as stated on
  <https://incompetech.com/music/royalty-free/index.html?isrc=USUAN1100676> (checked on 26 December 2026).
- **Source file:** <https://incompetech.com/music/royalty-free/mp3-royaltyfree/Ranz%20des%20Vaches.mp3>, SHA-1 `e04d0dbcb3b000a60312625e44af46e30ceb9a5c`.
- **Changes:** solo introduction and first phrase removed, cut to a loop, soft notes raised (`scripts/make_andante.py`).

The file keeps this licence. It is not under the licence of the code.

## Credit

"Ranz des Vaches" Kevin MacLeod (incompetech.com)
Licensed under Creative Commons: By Attribution 4.0 License
http://creativecommons.org/licenses/by/4.0/

## How the OGG was made

```
python3 scripts/make_andante.py "Ranz des Vaches.mp3" out
ffmpeg -y -i out/ranz_des_vaches_rossini.wav -c:a libvorbis -q:a 4 -map_metadata -1 -metadata TITLE="Ranz des Vaches" -metadata ARTIST="Kevin MacLeod (incompetech.com)" -metadata LICENSE="https://creativecommons.org/licenses/by/4.0/" ranz_des_vaches_rossini.ogg
```

- **Tools:** ffmpeg 6.1.1-3ubuntu5 (libavcodec 60.31.102, libavformat 60.16.101), libvorbis 1.3.7-1build3, Python 3.13.18, NumPy 2.5.3, on Ubuntu 24.04 amd64.
- **SHA-256 of the source MP3:** f0516f87f8419c934ef72ed28d2872a4db7028213de5b6a1a185a80fec1a9407
- **SHA-256 of the WAV in between:** e5fdf6b95599eb5147b87d1dc9ba7e0b2606ae82edabace8bcd26760394b8195
- **SHA-256 of the OGG in the app:** d66de8a602a984d4ce1b844bbfc076207133f78b70501a515813aadcb564d8ae
- **A rebuilt OGG has another SHA-256**, although the sound is the same: ffmpeg gives every Ogg file a random stream number. Compare the audio instead. `ffmpeg -v error -i FILE.ogg -map 0:a -c copy -f md5 -` must print `MD5=acdf8a9b08f85b427714b9fc870520ab`. A rebuild on 2026-12-26 with the tools above did.
