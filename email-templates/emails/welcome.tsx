import { Button, Heading, Link, Text } from "react-email";
import es from "../i18n/es.json";
import en from "../i18n/en.json";
import { Layout, type Locale, palette } from "./_layout";

// Variables que rellena el backend (EmailTemplate.WELCOME). Los marcadores se escriben tal cual
// para que el HTML exportado los conserve; Mustache los escapa al rellenar (ADR-0059 D2/S1).
export const variables = ["firstName", "dashboardUrl"] as const;

const dictionaries = { es, en };

type WelcomeProps = { locale?: Locale };

export function welcomeGreeting(locale: Locale): string {
  const t = dictionaries[locale].welcome;
  return `{{#firstName}}${t.greetingWithName}{{/firstName}}{{^firstName}}${t.greetingWithoutName}{{/firstName}}`;
}

export default function Welcome({ locale = "es" }: WelcomeProps) {
  const t = dictionaries[locale];
  return (
    <Layout locale={locale} preview={t.welcome.preview} strings={t.layout}>
      <Heading as="h1" style={styles.heading}>
        {welcomeGreeting(locale)}
      </Heading>
      <Text style={styles.paragraph}>{t.welcome.body}</Text>
      <Button href="{{dashboardUrl}}" style={styles.button}>
        {t.welcome.cta}
      </Button>
      <Text style={styles.fallback}>{t.welcome.fallbackLink}</Text>
      <Link href="{{dashboardUrl}}" style={styles.link}>
        {"{{dashboardUrl}}"}
      </Link>
    </Layout>
  );
}

export function welcomeText(locale: Locale): string {
  const t = dictionaries[locale];
  return [
    welcomeGreeting(locale),
    "",
    t.welcome.body,
    "",
    `${t.welcome.cta}: {{dashboardUrl}}`,
    "",
    "--",
    t.layout.footerSecurity,
    t.layout.footerNotice,
    "",
  ].join("\n");
}

export function welcomeSubject(locale: Locale): string {
  return dictionaries[locale].welcome.subject;
}

Welcome.PreviewProps = { locale: "es" } satisfies WelcomeProps;

const styles = {
  heading: { color: palette.text, fontSize: "24px", lineHeight: "32px", margin: "0 0 16px" },
  paragraph: { color: palette.text, fontSize: "16px", lineHeight: "24px", margin: "0 0 24px" },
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
