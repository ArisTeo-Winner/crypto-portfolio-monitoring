import { Heading, Text } from "react-email";
import es from "../i18n/es.json";
import en from "../i18n/en.json";
import { Layout, type Locale, palette } from "./_layout";

// C3 de ADR-0058: aviso final sin enlaces ni secretos; se envía antes de anonimizar el correo.
export const variables = [] as const;

const dictionaries = { es, en };

type Props = { locale?: Locale };

export default function AccountDeleted({ locale = "es" }: Props) {
  const t = dictionaries[locale];
  const c = t.accountDeleted;
  return (
    <Layout locale={locale} preview={c.preview} strings={t.layout}>
      <Heading as="h1" style={styles.heading}>
        {c.heading}
      </Heading>
      <Text style={styles.paragraph}>{c.body}</Text>
      <Text style={styles.paragraph}>{c.retention}</Text>
      <Text style={styles.notice}>{c.comeBack}</Text>
    </Layout>
  );
}

export function accountDeletedText(locale: Locale): string {
  const t = dictionaries[locale];
  const c = t.accountDeleted;
  return [
    c.heading,
    "",
    c.body,
    "",
    c.retention,
    "",
    c.comeBack,
    "",
    "--",
    t.layout.footerSecurity,
    t.layout.footerNotice,
    "",
  ].join("\n");
}

export function accountDeletedSubject(locale: Locale): string {
  return dictionaries[locale].accountDeleted.subject;
}

AccountDeleted.PreviewProps = { locale: "es" } satisfies Props;

const styles = {
  heading: { color: palette.text, fontSize: "24px", lineHeight: "32px", margin: "0 0 16px" },
  paragraph: { color: palette.text, fontSize: "16px", lineHeight: "24px", margin: "0 0 16px" },
  notice: { color: palette.muted, fontSize: "14px", lineHeight: "20px", margin: "8px 0 0" },
} as const;
