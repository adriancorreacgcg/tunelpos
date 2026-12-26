# TunelPOS

Puente entre un POS y una tarjeta real por lector CCID USB OTG.

- Detecta el lector por clase de interfaz CCID: OMNIKEY 3121, 3021, ACS.
- Se enlaza a una Pico por token y reenvía los APDU al POS.
- Foreground service con wake lock: sigue vivo con la pantalla apagada.

El APK sale del workflow `apk` como artifact descargable.
