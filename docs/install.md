# Instalación y gestión del rootfs

Estado: especificación de instalación; no es un instalador implementado.

## Requisitos

- Android ARM64 compatible.
- Espacio libre calculado a partir del manifiesto y margen temporal para archivo comprimido + staging.
- Conectividad para descargar la imagen o paquete oficial.
- Almacenamiento privado accesible a la app.
- El usuario acepta la licencia/avisos y el tamaño antes de iniciar.

## Flujo obligatorio

1. Seleccionar perfil Minimal/Standard/Full y mostrar tamaño estimado.
2. Descargar con reanudación a `cacheDir`/temporal.
3. Verificar firma del manifiesto y SHA-256 del artefacto.
4. Extraer en staging con protección contra traversal, symlink escape y entradas especiales.
5. Validar ARM64, loader, shell, dpkg, apt y release.
6. Escribir metadatos de instalación y sincronizar datos.
7. Activar rootfs con cambio atómico/recuperable.
8. Ejecutar smoke test del backend y abrir terminal solo si pasa.
9. Conservar backup temporal hasta completar el primer arranque.

## Reglas de recuperación

- Nunca borrar el rootfs válido antes de validar el nuevo.
- Si la app muere durante descarga, reanudar o descartar el parcial tras validar su estado.
- Si muere durante extracción, borrar solo staging y repetir.
- Si muere durante el cambio, resolver staging/active/backup con journal.
- Si el smoke test falla, revertir al rootfs anterior.
- No eliminar `/home` ni datos personales durante reparación.

## Integridad y cadena de suministro

Manifiesto versionado y firmado con clave de release; artefactos identificados por hash y tamaño. El hash no sustituye la firma del manifiesto. Registrar origen, release, snapshot y fecha. No ejecutar instaladores de terceros ni comandos recibidos desde una URL arbitraria.

## Operaciones de usuario

- Ver versión y perfil instalados.
- Verificar integridad.
- Actualizar paquetes con apt dentro del entorno.
- Exportar/importar datos personales.
- Reparar o reinstalar sin destruir datos sin confirmación explícita.
- Desinstalar borrando rootfs con explicación previa del alcance; no borrar automáticamente el ISO oficial ya verificado guardado para reutilizarlo en la siguiente instalación. Solo una limpieza explícita de caché debe eliminarlo.
- El ISO manual se recuerda mediante su URI persistible mientras Android conserve el permiso y los datos de OpenDeck; si el archivo o el permiso ya no están disponibles, hay que seleccionarlo otra vez.
