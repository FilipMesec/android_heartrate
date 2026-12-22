# TODO – sljedeći put

## 1. Pozadina: kardiogram na milimetarskom papiru
- Iza rezultata prikazati krivulju pulsa na milimetarskom papiru, u stilu EKG trake:
  svijetla podloga, crvenkasta mreža (sitna 1 mm i krupna 5 mm), tamna krivulja.
- Referenca (samo za stil; mrežu i krivulju crtamo sami u Compose Canvasu): stock slika EKG trake na milimetarskom papiru.
- Ideja: crtati stvarni filtrirani PPG signal (već postoje `processor.filtered` i `processor.beats`)
  kako se kreće po mreži, umjesto sadašnjeg opcionalnog grafa.
  Napomena: PPG nije EKG, pa krivulja neće imati P-QRS-T oblik.
  Odlučiti: stvarni signal ili stilizirani EKG impuls na svaki otkucaj.
