# ADR-0059: Plantillas de correo diseñadas con React Email, exportadas a HTML y rellenadas en el backend

**Status:** Accepted (2026-12-18)
**Date:** 2026-12-18
**Deciders:** Dueño del producto (aprobado 2026-12-18)
**Relacionados:** ADR-0055 (recuperación de contraseña), ADR-0056 (notificaciones), ADR-0057 (contrato de eventos), ADR-0058 (eliminación de cuenta), ADR-0049 (artefactos con `SHA256SUMS`)

## Context

### Regla que no cambia

El contenido de los correos (la plantilla HTML) y su envío ocurren **100 % en el backend** (Spring Boot). Nunca pasan por el frontend (Next.js):

- los correos llevan secretos (código de verificación, enlace de reset, enlaces de ADR-0058) que solo existen en el backend;
- el frontend no debe poder alterar qué se le envía a un usuario.

### Lo que hay hoy

Cuatro renderers en `user/application/service/` arman el HTML concatenando `String`s en Java:

| Clase | Correo |
|---|---|
| `WelcomeEmailRenderer` | Bienvenida tras verificar el correo (ADR-0057 1b) |
| `EmailVerificationEmailRenderer` | Código y enlace de verificación (ADR-0057 1c) |
| `PasswordResetEmailRenderer` | Enlace de recuperación (ADR-0055) |
| `PasswordChangedEmailRenderer` | Aviso de contraseña cambiada (ADR-0057 3) |

Problemas:

- **P1:** el diseño es mínimo (un `<h1>`, un párrafo y un botón en línea), sin marca, logo, pie legal ni layout común. Cada correo se ve distinto.
- **P2:** el texto es/en, el marcado y la lógica están mezclados en Java. Cambiar una coma obliga a recompilar y desplegar, y cada concatenación es un punto donde se puede olvidar `HtmlUtils.htmlEscape`.
- **P3:** la compatibilidad entre clientes de correo (Outlook, Gmail, Apple Mail, modo oscuro) no se prueba; el HTML a mano rara vez la resuelve.
- **P4:** ADR-0058 añade cuatro correos más (C1, C2, C2c, C3) y ADR-0056 prevé más. El patrón actual no escala.

Lo que funciona y se conserva: escapado con `HtmlUtils`, versión de texto plano en cada correo, envío por la ruta segura `SecureEmailSender` (sin outbox para correos con secretos) y textos bilingües.

## Decision

### D1. React Email solo en tiempo de diseño

Los correos se diseñan como componentes React con [React Email](https://react.email) y se **exportan a HTML estático** con marcadores. En producción el backend solo lee ese HTML y rellena las variables. **No hay Node en producción, ni en el build de Maven, ni en la imagen Docker.**

```
email-templates/                       # proyecto Node de diseño; no se despliega
├── package.json / package-lock.json   # versiones fijadas
├── emails/
│   ├── _layout.tsx                    # marca, logo, colores, pie legal común
│   ├── welcome.tsx
│   ├── email-verification.tsx
│   ├── password-reset.tsx
│   └── password-changed.tsx
├── i18n/es.json, i18n/en.json         # todos los textos visibles, incluido el asunto
└── scripts/export.ts                  # render() → .html + .txt por plantilla × idioma

src/main/resources/templates/email/    # salida versionada en git
├── welcome.es.html   welcome.es.txt   welcome.es.subject
├── welcome.en.html   welcome.en.txt   welcome.en.subject
├── …
├── manifest.json                      # plantilla → variables declaradas
└── SHA256SUMS
```

- Cada componente escribe **marcadores Mustache** (`{{firstName}}`, `{{dashboardUrl}}`) donde van datos del usuario. El export los deja intactos en el HTML.
- El export genera tres archivos por plantilla e idioma: HTML, texto plano (`render(..., { plainText: true })`) y asunto. Además genera `manifest.json` con la lista exacta de variables por plantilla.
- Vista previa en vivo con `npm run dev` (`email dev`), usando datos de ejemplo en `PreviewProps`.

### D2. Motor de plantillas en el backend

- **Puerto** `EmailTemplateRenderer` en `shared/application/port/out` (lo usan `user`, `notification` y los correos futuros):

  ```java
  RenderedEmail render(EmailTemplate template, String locale, Map<String, String> variables);
  record RenderedEmail(String subject, String html, String text) {}
  ```

  `EmailTemplate` es un enum (`WELCOME`, `EMAIL_VERIFICATION`, `PASSWORD_RESET`, `PASSWORD_CHANGED`, …) con el nombre del archivo y sus variables requeridas.
- **Adaptador** `MustacheEmailTemplateRenderer` en `shared/infrastructure/outbound/mail` con **JMustache** (`com.samskivert:jmustache`, sin dependencias transitivas):
  - escapado HTML por omisión en `{{ }}`; el texto plano y el asunto usan un compilador sin escapado HTML;
  - modo estricto: una variable faltante lanza excepción;
  - plantillas leídas y compiladas una sola vez al arrancar; falla el arranque si falta un archivo para algún `EmailTemplate` × idioma;
  - idioma desconocido → `es`.
- Los renderers actuales quedan como **adaptadores delgados**: construyen el mapa de variables (URL, nombre, código), llaman al puerto y devuelven el `SecureEmail` de siempre. El envío no cambia.

### D3. Reglas de seguridad

| Regla | Control |
|---|---|
| S1. Todo dato del usuario se escapa | Solo `{{ }}`; está **prohibido** `{{{ }}}` y `{{& }}`. Una prueba revisa todas las plantillas. |
| S2. URLs solo del backend | Las URL se arman en Java desde `app.frontend-base-url`. Se valida `https` (o `http://localhost` en pruebas) antes de rellenar. Ninguna variable de URL viene del cliente. |
| S3. Secretos fuera de plantillas y logs | Código y tokens llegan como variables en memoria por la ruta segura (ADR-0056 D1). La plantilla nunca los contiene. El adaptador no registra variables ni el HTML resultante. |
| S4. Sin rastreo ni recursos de terceros | Sin píxeles de seguimiento ni fuentes remotas. El logo se sirve desde una URL propia HTTPS o va incrustado. |
| S5. La cadena npm no llega a producción | Node corre solo en el equipo de diseño y en CI. Lockfile obligatorio, `npm ci` y `npm audit --audit-level=high` en CI. |
| S6. Asunto sin datos personales | Una prueba exige que los `.subject` no tengan variables. |

### D4. Integridad entre diseño y backend

1. **CI:** `npm ci && npm run export` y `git diff --exit-code src/main/resources/templates/email/`. Si alguien edita un `.tsx` y no exporta, o edita el HTML a mano, CI falla.
2. **`EmailTemplateChecksumsTest`:** compara cada archivo contra `SHA256SUMS` y exige LF, igual que `TerminologyContractChecksumsTest`.
3. **`EmailTemplateVariablesTest`:**
   - las variables de cada plantilla (según `manifest.json` y el análisis del HTML) son **exactamente** las de su `EmailTemplate`, ni de más ni de menos;
   - cada `EmailTemplate` tiene sus archivos en es y en.
4. **Snapshot por renderer:** renderiza con datos fijos y compara contra un archivo esperado. Incluye un caso con `<script>` en el nombre, que debe salir escapado.
5. **`.gitattributes`:** `src/main/resources/templates/email/** text eol=lf`.

### D5. Arquitectura

- El puerto vive en `shared` porque lo usan varios módulos. El adaptador vive en `shared/infrastructure`.
- Reglas ArchUnit nuevas:
  - ninguna clase fuera de `shared.infrastructure.outbound.mail` depende de `com.samskivert.mustache`;
  - las clases `*EmailRenderer` no contienen literales HTML. Se verifica con una prueba que busca `"<"` en sus constantes de cadena; es una verificación aproximada, documentada como tal.
- `email-templates/` queda fuera del classpath y del `.dockerignore`, y no lo toca Spotless de Java.

## Options Considered

### Opción A: dejar el HTML en Java (hoy)

| Dimensión | Evaluación |
|---|---|
| Complejidad | Baja |
| Diseño | Pobre; sin layout común |
| Mantenimiento | Malo: cada cambio de texto recompila |
| Seguridad | Escapado manual en cada concatenación |

**Pros:** sin herramientas nuevas.
**Contras:** P1–P4 siguen.

### Opción B: Thymeleaf con HTML escrito a mano

| Dimensión | Evaluación |
|---|---|
| Complejidad | Media |
| Diseño | Depende de escribir HTML para correo a mano (tablas, estilos en línea, Outlook) |
| Mantenimiento | Mejor: plantillas fuera de Java |
| Seguridad | Buena: escapado por omisión |

**Pros:** sin Node; dependencia muy conocida en Spring.
**Contras:** la compatibilidad entre clientes de correo es trabajo manual y frágil; no hay vista previa moderna; Thymeleaf es pesado para cuatro a diez plantillas.

### Opción C: React Email en diseño + HTML exportado + JMustache (**elegida**)

| Dimensión | Evaluación |
|---|---|
| Complejidad | Media: proyecto Node de diseño y pruebas de integridad |
| Diseño | Moderno, componentes reutilizables, compatibilidad resuelta por la herramienta |
| Mantenimiento | Bueno: textos en JSON, layout común, vista previa en vivo |
| Seguridad | Buena: escapado por omisión, Node fuera de producción |

**Pros:** resuelve P1–P4 sin agregar nada al runtime salvo una librería pequeña.
**Contras:** dos ecosistemas en un repo; cambiar un correo requiere exportar.

### Opción D: renderizar con React Email en producción (servicio Node)

| Dimensión | Evaluación |
|---|---|
| Complejidad | Alta: otro servicio que desplegar y vigilar |
| Seguridad | Peor: los secretos viajarían a otro proceso y la cadena npm llegaría a producción |

**Pros:** datos reales en la vista previa.
**Contras:** contradice la regla de que todo ocurre en el backend Spring y amplía la superficie de ataque.

## Trade-off Analysis

C cuesta un proyecto Node de diseño, pero ese costo se queda fuera de producción. B evita Node a cambio de escribir a mano el HTML más difícil (compatibilidad con Outlook y modo oscuro). D da la mejor experiencia de diseño, pero mueve secretos fuera del backend.

Las pruebas de D4 convierten el riesgo principal de C, que el HTML commiteado y el diseño se desincronicen, en un fallo de CI.

## Consequences

- **Más fácil:**
  - cambiar el diseño o el texto de un correo sin tocar Java;
  - mantener una sola marca en todos los correos;
  - sumar los correos de ADR-0058 y de notificaciones;
  - revisar el diseño con vista previa.
- **Más difícil:**
  - mantener Node y sus dependencias en el repo;
  - recordar exportar después de editar (CI lo exige).
- **A revisar:**
  - si el módulo `notification` (ADR-0056) termina siendo el dueño de todas las plantillas, mover el puerto de `shared` a `notification`;
  - si se agregan más idiomas, generar los archivos por idioma desde `i18n/`.

## Action Items

1. [x] **F1, piloto** (rama `feature/email-templates-adr0059`; ver Notas de implementación):
   - crear `email-templates/` con `_layout.tsx`, `welcome.tsx`, `i18n/es.json`, `i18n/en.json` y `scripts/export.ts`;
   - exportar a `src/main/resources/templates/email/`;
   - agregar JMustache, el puerto `EmailTemplateRenderer` y el adaptador;
   - migrar `WelcomeEmailRenderer`;
   - pruebas de D4 y reglas de D5;
   - `.gitattributes`.
2. [ ] **F2:** migrar `EmailVerificationEmailRenderer`, `PasswordResetEmailRenderer` y `PasswordChangedEmailRenderer`, conservando sus pruebas actuales de contenido y escapado.
3. [ ] **F3:** construir con plantillas los correos C1, C2, C2c y C3 de ADR-0058.
4. [x] **CI:** `.github/workflows/email-templates.yml` (export, comparación, `npm audit`, typecheck).
5. [x] **Documentación:** `email-templates/README.md` explica cómo previsualizar, exportar y agregar una plantilla nueva.

## Notas de implementación (F1, 2026-12-18)

- **Paquete:** `@react-email/components` está deprecado en npm. Se usa el paquete unificado `react-email` 6.11.21, que trae los componentes, `render` y la CLI `email dev`. Versiones exactas en `package.json` y lockfile; `npm audit` sin vulnerabilidades.
- **Texto plano:** no se genera con `render(..., { plainText: true })`, porque su conversión pasa los títulos a mayúsculas y alteraría los marcadores (`{{FIRSTNAME}}`). Cada plantilla exporta su función `<nombre>Text(locale)` construida desde `i18n/`.
- **Saludo condicional:** las secciones Mustache `{{#firstName}}…{{/firstName}}{{^firstName}}…{{/firstName}}` evitan una variable `greeting` armada en Java. El adaptador usa `emptyStringIsFalse(true)`.
- **Validación al arrancar:** además de las pruebas, `MustacheEmailTemplateRenderer` comprueba al crearse que existan los archivos de cada plantilla × idioma, que no haya `{{{ }}}` ni `{{& }}`, que el asunto no tenga variables y que las variables usadas sean exactamente las de `EmailTemplate`. Si algo falla, la aplicación no arranca.
- **Escapado de URL:** JMustache escapa también `=` como `&#x3D;` dentro de `href`. Es HTML válido y los clientes de correo lo decodifican.
- **Regla ArchUnit "sin HTML literal en `*EmailRenderer`":** se agrega en F2, cuando los otros tres renderers estén migrados; hoy fallaría por ellos. En F1 están las reglas de D5 sobre la dependencia de Mustache.
- **Marca:** el nombre visible es "Crypto Portfolio Monitor" (`i18n/*.json`, `layout.brand`); cámbialo ahí si la marca final es otra.
