import { Button, Heading, Link, Text } from "react-email";
import es from "../i18n/es.json";
import en from "../i18n/en.json";
import { Layout, type Locale, palette } from "./_layout";

// C2 de ADR-0058: lleva el enlace de cancelación; sale solo por la ruta segura.
export const variables = ["scheduledForLocal", "scheduledForUtc", "cancelUrl"] as const;

const dictionaries = { es, en };

type Props = { locale?: Locale };

export default function AccountDeletionScheduled({ locale = "es" }: Props) {
  const t = dictionaries[locale];
  const c = t.accountDeletionScheduled;
  return (
    <Layout locale={locale} preview={c.preview} strings={t.layout}>
      <Heading as="h1" style={styles.heading}>
        {c.heading}
      </Heading>
      <Text style={styles.paragraph}>{c.body}</Text>
      <Text style={styles.when}>{c.when}</Text>
      <Text style={styles.paragraph}>{c.what}</Text>
      <Text style={styles.paragraph}>{c.notYou}</Text>
      <Button href="{{cancelUrl}}" style={styles.button}>
        {c.cta}
      </Button>
      <Text style={styles.fallback}>{c.fallbackLink}</Text>
      <Link href="{{cancelUrl}}" style={styles.link}>
        {"{{cancelUrl}}"}
      </Link>
    </Layout>
  );
}

export function accountDeletionScheduledText(locale: Locale): string {
  const t = dictionaries[locale];
  const c = t.accountDeletionScheduled;
  return [
    c.heading,
    "",
    c.body,
    "",
    c.when,
    "",
    c.what,
    "",
    c.notYou,
    `${c.cta}: {{cancelUrl}}`,
    "",
    "--",
    t.layout.footerSecurity,
    t.layout.footerNotice,
    "",
  ].join("\n");
}

export function accountDeletionScheduledSubject(locale: Locale): string {
  return dictionaries[locale].accountDeletionScheduled.subject;
}

AccountDeletionScheduled.PreviewProps = { locale: "es" } satisfies Props;

const styles = {
  heading: { color: palette.text, fontSize: "24px", lineHeight: "32px", margin: "0 0 16px" },
  paragraph: { color: palette.text, fontSize: "16px", lineHeight: "24px", margin: "0 0 16px" },
  when: {
    backgroundColor: palette.background,
    borderRadius: "8px",
    color: palette.text,
    fontSize: "16px",
    fontWeight: 600,
    lineHeight: "24px",
    margin: "0 0 16px",
    padding: "12px 16px",
  },
  button: {
    backgroundColor: palette.primary,
    borderRadius: "8px",
    color: "#ffffff",
    display: "inline-block",
    fontSize: "16px",
    fontWeight: 600,
    padding: "12px 24px",
    textDecoration: "none",
  },
  fallback: { color: palette.muted, fontSize: "13px", lineHeight: "20px", margin: "24px 0 4px" },
  link: { color: palette.primary, fontSize: "13px", wordBreak: "break-all" as const },
} as const;
