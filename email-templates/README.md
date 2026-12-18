# Plantillas de correo (ADR-0059)

Los correos se **diseñan** aquí con [React Email](https://react.email) y se **exportan** a HTML
estático en `src/main/resources/templates/email/`. El backend (Spring Boot) solo lee ese HTML y
rellena las variables con JMustache. Node no corre en producción ni en el build de Maven.

## Requisitos

Node ≥ 20.19 (CI usa 22).

## Comandos

```bash
npm ci              # instala exactamente lo del lockfile
npm run dev         # vista previa en http://localhost:3001
npm run export      # regenera src/main/resources/templates/email (html, txt, subject, manifest, SHA256SUMS)
npm run typecheck
```

Después de cambiar cualquier `.tsx` o `i18n/*.json`, ejecuta `npm run export` y commitea **también**
lo exportado. CI vuelve a exportar y falla si hay diferencias.

## Reglas (ADR-0059 D3)

- Los datos del usuario van como marcadores `{{variable}}`. Mustache los escapa al rellenar.
  **Prohibido** `{{{ }}}` y `{{& }}`: el export y el backend fallan si aparecen.
- Secciones permitidas: `{{#var}}…{{/var}}` (si no está vacía) y `{{^var}}…{{/var}}` (si está vacía).
- El asunto no lleva variables.
- Las variables que terminan en `Url` solo aceptan `https://` (o `http://localhost` en desarrollo).
  Las URL se arman en Java, nunca vienen del cliente.
- Sin imágenes, fuentes ni scripts externos (sin rastreo).
- Nunca pongas un secreto o dato real en `PreviewProps`.

## Agregar una plantilla

1. Crea `emails/<nombre>.tsx` usando `Layout` y exporta `variables`, `<nombre>Text` y
   `<nombre>Subject` (ver `welcome.tsx`).
2. Agrega sus textos en `i18n/es.json` y `i18n/en.json`.
3. Regístrala en `TEMPLATES` de `scripts/export.tsx`.
4. Agrega la constante en `EmailTemplate` (Java) con **las mismas** variables.
5. `npm run export`, y en el backend un renderer que llame a `EmailTemplateRenderer`.

`EmailTemplateArtifactsTest` y el arranque de la aplicación verifican que todo coincida.
