import type { ReactNode } from "react";
import {
  Body,
  Container,
  Head,
  Hr,
  Html,
  Preview,
  Section,
  Text,
} from "react-email";

export type Locale = "es" | "en";

export type LayoutStrings = {
  brand: string;
  footerNotice: string;
  footerSecurity: string;
};

type LayoutProps = {
  locale: Locale;
  preview: string;
  strings: LayoutStrings;
  children: ReactNode;
};

// Estilos en línea y tablas (los genera React Email): es lo único que respetan Outlook y Gmail.
// Sin imágenes ni fuentes remotas (ADR-0059 S4): la marca va como texto.
export function Layout({ locale, preview, strings, children }: LayoutProps) {
  return (
    <Html lang={locale} dir="ltr">
      <Head>
        <meta name="color-scheme" content="light only" />
        <meta name="supported-color-schemes" content="light only" />
      </Head>
      <Preview>{preview}</Preview>
      <Body lang={locale} style={styles.body}>
        <Container style={styles.container}>
          <Section style={styles.header}>
            <Text style={styles.brand}>{strings.brand}</Text>
          </Section>
          <Section style={styles.content}>{children}</Section>
          <Hr style={styles.hr} />
          <Section style={styles.footer}>
            <Text style={styles.footerText}>{strings.footerSecurity}</Text>
            <Text style={styles.footerText}>{strings.footerNotice}</Text>
          </Section>
        </Container>
      </Body>
    </Html>
  );
}

export const palette = {
  primary: "#2563eb",
  danger: "#dc2626",
  text: "#0f172a",
  muted: "#64748b",
  border: "#e2e8f0",
  background: "#f1f5f9",
};

const fontFamily =
  "-apple-system, BlinkMacSystemFont, 'Segoe UI', Roboto, Helvetica, Arial, sans-serif";

const styles = {
  body: { backgroundColor: palette.background, fontFamily, margin: 0, padding: "24px 0" },
  container: {
    backgroundColor: "#ffffff",
    border: `1px solid ${palette.border}`,
    borderRadius: "12px",
    maxWidth: "560px",
    margin: "0 auto",
    overflow: "hidden",
  },
  header: { backgroundColor: palette.primary, padding: "20px 32px" },
  brand: { color: "#ffffff", fontSize: "18px", fontWeight: 700, margin: 0 },
  content: { padding: "32px" },
  hr: { borderColor: palette.border, margin: 0 },
  footer: { padding: "20px 32px" },
  footerText: { color: palette.muted, fontSize: "12px", lineHeight: "18px", margin: "0 0 8px" },
} as const;
