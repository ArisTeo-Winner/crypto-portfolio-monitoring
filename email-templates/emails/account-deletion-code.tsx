import { Button, Heading, Link, Text } from "react-email";
import es from "../i18n/es.json";
import en from "../i18n/en.json";
import { Layout, type Locale, palette } from "./_layout";

// C1 de ADR-0058: lleva el código y el enlace de confirmación; sale solo por la ruta segura.
export const variables = ["code", "confirmUrl", "expiresInMinutes"] as const;

const dictionaries = { es, en };

type Props = { locale?: Locale };

export default function AccountDeletionCode({ locale = "es" }: Props) {
  const t = dictionaries[locale];
  const c = t.accountDeletionCode;
  return (
    <Layout locale={locale} preview={c.preview} strings={t.layout}>
      <Heading as="h1" style={styles.heading}>
        {c.heading}
      </Heading>
      <Text style={styles.paragraph}>{c.body}</Text>
      <Text style={styles.code}>{"{{code}}"}</Text>
      <Text style={styles.muted}>{c.expires}</Text>
      <Text style={styles.paragraph}>{c.orButton}</Text>
      <Button href="{{confirmUrl}}" style={styles.button}>
        {c.cta}
      </Button>
      <Text style={styles.notice}>{c.notYou}</Text>
      <Text style={styles.fallback}>{c.fallbackLink}</Text>
      <Link href="{{confirmUrl}}" style={styles.link}>
        {"{{confirmUrl}}"}
      </Link>
    </Layout>
  );
}

export function accountDeletionCodeText(locale: Locale): string {
  const t = dictionaries[locale];
  const c = t.accountDeletionCode;
  return [
    c.heading,
    "",
    c.body,
    "",
    "{{code}}",
    "",
    c.expires,
    "",
    `${c.cta}: {{confirmUrl}}`,
    "",
    c.notYou,
    "",
    "--",
    t.layout.footerSecurity,
    t.layout.footerNotice,
    "",
  ].join("\n");
}

export function accountDeletionCodeSubject(locale: Locale): string {
  return dictionaries[locale].accountDeletionCode.subject;
}

AccountDeletionCode.PreviewProps = { locale: "es" } satisfies Props;

const styles = {
  heading: { color: palette.text, fontSize: "24px", lineHeight: "32px", margin: "0 0 16px" },
  paragraph: { color: palette.text, fontSize: "16px", lineHeight: "24px", margin: "0 0 16px" },
  code: {
    backgroundColor: palette.background,
    borderRadius: "8px",
    color: palette.text,
    fontFamily: "'SFMono-Regular', Consolas, 'Liberation Mono', monospace",
    fontSize: "32px",
    fontWeight: 700,
    letterSpacing: "8px",
    margin: "0 0 8px",
    padding: "16px",
    textAlign: "center" as const,
  },
  muted: { color: palette.muted, fontSize: "14px", lineHeight: "20px", margin: "0 0 24px" },
  button: {
    backgroundColor: palette.danger,
    borderRadius: "8px",
    color: "#ffffff",
    display: "inline-block",
    fontSize: "16px",
    fontWeight: 600,
    padding: "12px 24px",
    textDecoration: "none",
  },
  notice: { color: palette.text, fontSize: "14px", lineHeight: "20px", margin: "24px 0 0" },
  fallback: { color: palette.muted, fontSize: "13px", lineHeight: "20px", margin: "24px 0 4px" },
  link: { color: palette.primary, fontSize: "13px", wordBreak: "break-all" as const },
} as const;
