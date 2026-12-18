// Exporta cada plantilla × idioma a src/main/resources/templates/email (ADR-0059 D1):
//   <nombre>.<locale>.html, <nombre>.<locale>.txt, <nombre>.<locale>.subject
// más manifest.json (variables por plantilla) y SHA256SUMS. Salida determinista y en LF:
// CI vuelve a exportar y falla si difiere de lo commiteado.
import { createHash } from "node:crypto";
import { mkdirSync, readFileSync, readdirSync, rmSync, writeFileSync } from "node:fs";
import { dirname, join, resolve } from "node:path";
import { fileURLToPath } from "node:url";
import { render } from "react-email";
import type { Locale } from "../emails/_layout";
import Welcome, {
  variables as welcomeVariables,
  welcomeSubject,
  welcomeText,
} from "../emails/welcome";

type TemplateDefinition = {
  name: string;
  variables: readonly string[];
  html: (locale: Locale) => Promise<string>;
  text: (locale: Locale) => string;
  subject: (locale: Locale) => string;
};

const LOCALES: readonly Locale[] = ["es", "en"];

const TEMPLATES: readonly TemplateDefinition[] = [
  {
    name: "welcome",
    variables: welcomeVariables,
    html: (locale) => render(<Welcome locale={locale} />),
    text: welcomeText,
    subject: welcomeSubject,
  },
];

const here = dirname(fileURLToPath(import.meta.url));
const OUT_DIR = resolve(here, "../../src/main/resources/templates/email");

const PLACEHOLDER = /\{\{\s*[#^/]?\s*([A-Za-z][A-Za-z0-9_]*)\s*\}\}/g;
const UNESCAPED = /\{\{\{|\{\{\s*&/;

function placeholdersIn(content: string): Set<string> {
  const found = new Set<string>();
  for (const match of content.matchAll(PLACEHOLDER)) {
    found.add(match[1]);
  }
  return found;
}

function assertSafe(file: string, content: string, allowed: readonly string[], subject: boolean) {
  if (UNESCAPED.test(content)) {
    throw new Error(`${file}: {{{ }}} y {{& }} están prohibidos (ADR-0059 S1)`);
  }
  const found = placeholdersIn(content);
  if (subject && found.size > 0) {
    throw new Error(`${file}: el asunto no puede llevar variables (ADR-0059 S6)`);
  }
  for (const name of found) {
    if (!allowed.includes(name)) {
      throw new Error(`${file}: variable no declarada {{${name}}}`);
    }
  }
}

function toLf(content: string): string {
  const normalized = content.replace(/\r\n?/g, "\n");
  return normalized.endsWith("\n") ? normalized : `${normalized}\n`;
}

async function main() {
  rmSync(OUT_DIR, { recursive: true, force: true });
  mkdirSync(OUT_DIR, { recursive: true });

  const manifest: Record<string, { locales: string[]; variables: string[] }> = {};

  for (const template of TEMPLATES) {
    const used = new Set<string>();
    for (const locale of LOCALES) {
      const files: Array<[string, string, boolean]> = [
        [`${template.name}.${locale}.html`, await template.html(locale), false],
        [`${template.name}.${locale}.txt`, template.text(locale), false],
        [`${template.name}.${locale}.subject`, template.subject(locale), true],
      ];
      for (const [file, raw, isSubject] of files) {
        const content = isSubject ? `${raw.trim()}\n` : toLf(raw);
        assertSafe(file, content, template.variables, isSubject);
        placeholdersIn(content).forEach((name) => used.add(name));
        writeFileSync(join(OUT_DIR, file), content, "utf8");
      }
    }
    const declared = [...template.variables].sort();
    const unused = declared.filter((name) => !used.has(name));
    if (unused.length > 0) {
      throw new Error(`${template.name}: variables declaradas sin usar: ${unused.join(", ")}`);
    }
    manifest[template.name] = { locales: [...LOCALES], variables: declared };
  }

  writeFileSync(
    join(OUT_DIR, "manifest.json"),
    `${JSON.stringify({ version: 1, templates: manifest }, null, 2)}\n`,
    "utf8",
  );

  const sums = readdirSync(OUT_DIR)
    .filter((file) => file !== "SHA256SUMS")
    .sort()
    .map((file) => {
      const hash = createHash("sha256");
      hash.update(readFileSync(join(OUT_DIR, file)));
      return `${hash.digest("hex")}  ${file}`;
    });
  writeFileSync(join(OUT_DIR, "SHA256SUMS"), `${sums.join("\n")}\n`, "utf8");

  console.log(`Exportadas ${TEMPLATES.length} plantilla(s) × ${LOCALES.length} idioma(s) a ${OUT_DIR}`);
}

main().catch((error: unknown) => {
  console.error(error);
  process.exit(1);
});
