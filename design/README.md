# design/

Fuentes de diseño. `kali_dragon_rive/` — proyecto Rive CLI del loader
(dragón Kali ouroboros, artboard 500×500, animaciones LoopSpin /
OuterRingSpin / DragonPulse). El `.riv` compilado requiere `rive login`
(ver README interno); la app NO depende de Rive: el loader se implementó
nativamente con VectorDrawable + AnimatedVectorDrawable
(`app/res/drawable/kali_dragon_loader.xml`, convertido desde el SVG de
este paquete) y el mismo dragón es el icono de la app.
