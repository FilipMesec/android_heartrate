# TODO – sljedeći put

## 1. Pozadina: kardiogram na milimetarskom papiru
- Iza rezultata prikazati krivulju pulsa na milimetarskom papiru, u stilu EKG trake:
  svijetla podloga, crvenkasta mreža (sitna 1 mm i krupna 5 mm), tamna krivulja.
- Referenca (samo za stil; mrežu i krivulju crtamo sami u Compose Canvasu): stock slika EKG trake na milimetarskom papiru.
- Ideja: crtati stvarni filtrirani PPG signal (već postoje `processor.filtered` i `processor.beats`)
  kako se kreće po mreži, umjesto sadašnjeg opcionalnog grafa.
  Napomena: PPG nije EKG, pa krivulja neće imati P-QRS-T oblik.
  Odlučiti: stvarni signal ili stilizirani EKG impuls na svaki otkucaj.

## 2. Indikacija ispravne kamere (pregled kamere)
- Problem: od tri stražnje kamere snima samo jedna (srednja), pa korisnik ne zna na koju staviti prst.
  Sada se otvara `cameraId 0` (prva stražnja s bljeskalicom). Na Samsungu je to vjerojatno logička
  kamera koja koristi glavni (wide) senzor: provjeriti preko `getPhysicalCameraIds()` / `LENS_INFO_*`.
- Rješenje kao na iPhoneu: mali prozor s mutnim pregledom onoga što kamera vidi.
  Kad je prst na ispravnoj kameri, pregled postane jednoliko crven.
  - Dodati drugi izlaz (SurfaceView/TextureView) u istu Camera2 sesiju, uz postojeći YUV ImageReader,
    ili složiti pregled iz postojećih YUV frameova (mala sličica, jeftino; bez dodatnog streama).
  - Zamućenje: niska rezolucija + skaliranje, ili `Modifier.blur` (API 31+); minSdk je 26,
    pa za starije uređaje koristiti downscale.
  - Uz pregled kratka poruka, npr. „Prst na kameri” / „Pomakni prst na srednju kameru”.
  - Paziti da dodatni stream ne poremeti 30 fps i zaključanu ekspoziciju.
