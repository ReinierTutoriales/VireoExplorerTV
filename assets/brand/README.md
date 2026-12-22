# Identidad de VireoExplorerTV

`approved-lockup.png` (1024 × 441) es el logotipo aprobado por el propietario el 2026-12-22. Se partió de `assets/brand/approved-source.png` de VireoLumaTV-browser y solo se sustituyeron las letras del nombre. La insignia, el halo, el fondo, la forma redondeada y la etiqueta «android tv» conservan sus píxeles originales. Las letras «ireoExplorer» y «TV» son Outfit Bold (SIL OFL 1.1). Tienen la altura y las líneas base de «ireoLumaTV» y «Browser», con un espaciado de −3 px. «TV» está centrado en x = 548,5 para dejar un hueco visible con la «p». No se distribuye ninguna fuente.

El banner `drawable-nodpi/banner_art.png` (640 × 360, opaco) usa las mismas transformaciones que `scripts/BrandImages.java` de VireoLumaTV-browser:
- Insignia plana `#05F1F5` con la geometría de `emblem.properties` de VireoFlux (anillo 245/200 y los mismos ocho vértices), anillo de 175,5 px centrado en (152,6, 180).
- Primera línea a escala 329/573 y segunda a 59/81, centradas en x = 416,5. Las letras de cada línea se escalan desde su propia capa para no cortar el descendente de la «p».
- Etiqueta «android tv» copiada del recorte original a escala 50/61. Es idéntica píxel a píxel a la de Luma.

`mipmap-anydpi/banner.xml` la declara en 160 × 90 dp. Los iconos son los vectores de Luma: adaptativo de 65 dp sobre 108 dp con fondo negro y, antes de API 26, disco negro de 44 dp con insignia de 36 dp.
