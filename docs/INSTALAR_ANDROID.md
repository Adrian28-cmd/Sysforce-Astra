# Instalar WayraGo en Android

Esta guía usa el proyecto Android que está en `app/android/`. La app se llama **WayraGo**, su `applicationId` es `com.aistudio.wayrago.kpxmrz`, `versionName` actual es `1.0` y requiere Android 7.0/API 24 o superior. La interfaz está hecha con Jetpack Compose y la capa de red usa Retrofit, Moshi y OkHttp.

## Requisitos de compilación

- Android Studio actualizado, con Android SDK Platform 36 y sus Build Tools.
- JDK 17 o superior para Gradle/Android Gradle Plugin 9. Android Studio puede usar su JBR integrado.
- Conexión a Internet para descargar Gradle y dependencias durante la primera sincronización.
- Un emulador API 24+ o dispositivo Android API 24+ con depuración USB para instalar por `adb`.
- Git LFS solo es necesario para clonar también los datos grandes de la competencia. La app Android no depende de esos archivos para compilar.

## Abrir y ejecutar desde Android Studio

1. Clona el repositorio (opcionalmente con Git LFS) y abre la carpeta `app/android` como proyecto existente.
2. Acepta la sincronización de Gradle y la instalación de las plataformas SDK que Android Studio solicite.
3. Selecciona la configuración `app` y un emulador/dispositivo API 24+.
4. Pulsa **Run**. La app consulta el backend configurado en `app/build.gradle.kts` por HTTPS.

El proyecto permite compilar sin `google-services.json` (el plugin está configurado para advertir si falta). No añadas ese archivo salvo que se configure realmente un servicio de Google/Firebase que lo requiera.

## Crear e instalar un APK debug

En Android Studio: **Build > Build Bundle(s) / APK(s) > Build APK(s)**. El APK debug queda normalmente en:

```text
app/android/app/build/outputs/apk/debug/app-debug.apk
```

Con un dispositivo conectado y `adb` disponible:

```bash
adb install -r app/android/app/build/outputs/apk/debug/app-debug.apk
```

También puedes copiar el APK al teléfono e instalarlo. Android puede pedir que habilites temporalmente “Instalar apps desconocidas” para el gestor de archivos que lo abre. Solo instala APK obtenidos de una fuente confiable.

El repositorio actualmente no contiene APK/AAB precompilado. Hay que generar el APK siguiendo estos pasos. Para distribuirlo, compila y firma una versión release con el keystore privado del equipo; el APK debug no es un artefacto de publicación.

## Firma de release

El build `release` espera un keystore privado. El script lee `KEYSTORE_PATH`, `STORE_PASSWORD` y `KEY_PASSWORD`; el alias configurado es `upload`. Nunca subas el almacén `.jks` ni sus contraseñas al repositorio o a un issue. Sin ese keystore y las credenciales correctas, no se puede producir una release firmada ni actualizar una instalación firmada previamente.

## Conexión con Sysforce

La URL base se define en `app/android/app/build.gradle.kts` como `https://13.185.181.113` y se expone como `BuildConfig.SYSFORCE_BASE_URL`. La app no requiere una clave API en el cliente. Requiere acceso a Internet; solicita ubicación aproximada (`ACCESS_COARSE_LOCATION`) para la función basada en ubicación. La selección manual de localidad no depende de conceder ubicación.

Si la instancia usa otro dominio/IP, cambia la URL de compilación y crea un nuevo APK. Una conexión TLS válida para el hostname es necesaria; no desactives la validación de certificados para sortear errores.

## Diagnóstico inicial

- Si Android Studio no sincroniza: confirma que abrió `app/android`, usa JDK 17+ y tiene SDK Platform 36 instalado.
- Si no se encuentra el dispositivo: habilita opciones de desarrollador y depuración USB, acepta la huella del computador y ejecuta `adb devices`.
- Si la app abre pero las pantallas quedan vacías: revisa [Servidor y API](SERVIDOR_Y_API.md). El servidor puede estar accesible y aun así no tener datos publicados.
- `404 NO_PUBLISHED_DATA` significa que el recurso solicitado no tiene datos publicados; no es una falla de instalación.
- Si la app informa error de red, comprueba desde el teléfono que el host HTTPS responde y que la hora/fecha del dispositivo son correctas.
- Si la instalación informa conflicto de firma, desinstala primero la versión anterior o instala un APK firmado con la misma clave que esa versión.

## Componentes principales de la app

- `app/src/main/java/com/example/data/remote/`: cliente HTTP, modelos, formatos de hora y parseo JSON.
- `app/src/main/java/com/example/data/repository/`: acceso remoto y repositorios de la app.
- `app/src/main/java/com/example/ui/state/`: coordinación de salud, manifiesto, localidades, paquete, mapa y vencimiento demo.
- `app/src/main/java/com/example/ui/screens/`: inicio, selección de localidad, mapa, historial, avisos, descargas, lugares y ajustes.

