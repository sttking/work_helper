// The shell's only screens of its own: the server's address, the sign-in that waits in the browser, and no connection.
import { type ReactNode, useState } from "react";
import { ActivityIndicator, Pressable, StyleSheet, Text, TextInput, View } from "react-native";
import { serverOrigin } from "../core/address";
import type { Words } from "../core/strings";

export interface Look {
  ground: string;
  text: string;
  weak: string;
  line: string;
  brand: string;
  onBrand: string;
}

// quring-web's own tokens (styles/tokens.css), light and dark.
export const LIGHT: Look = { ground: "#ffffff", text: "#333333", weak: "#666666", line: "#e5e7eb", brand: "#1785ff", onBrand: "#ffffff" };
export const DARK: Look = { ground: "#1e1e1e", text: "#d4d4d4", weak: "#a0a0a0", line: "#3e3e42", brand: "#1785ff", onBrand: "#ffffff" };

function Screen({ look, title, line, children }: { look: Look; title: string; line?: string; children?: ReactNode }) {
  return (
    <View style={[StyleSheet.absoluteFill, styles.screen, { backgroundColor: look.ground }]}>
      <Text accessibilityRole="header" style={[styles.title, { color: look.text }]}>{title}</Text>
      {line !== undefined && <Text style={[styles.line, { color: look.weak }]}>{line}</Text>}
      {children}
    </View>
  );
}

function Press({ look, label, onPress, main }: { look: Look; label: string; onPress: () => void; main?: boolean }) {
  return (
    <Pressable accessibilityRole="button" onPress={onPress} style={[styles.press, main && { backgroundColor: look.brand }]}>
      <Text style={[styles.pressText, { color: main ? look.onBrand : look.weak }]}>{label}</Text>
    </Pressable>
  );
}

export function Waiting({ look }: { look: Look }) {
  return (
    <View style={[StyleSheet.absoluteFill, styles.screen, { backgroundColor: look.ground }]}>
      <ActivityIndicator color={look.weak} />
    </View>
  );
}

export function AddressScreen({ look, words, now, onOpen }: { look: Look; words: Words; now: string; onOpen: (origin: string) => void }) {
  const [typed, setTyped] = useState(now);
  const [bad, setBad] = useState(false);
  const open = () => {
    const origin = serverOrigin(typed);
    if (origin === null) setBad(true);
    else onOpen(origin);
  };
  return (
    <Screen look={look} title={words.addressTitle} line={bad ? words.addressBad : words.addressLine}>
      <TextInput autoFocus value={typed} onChangeText={(v) => { setTyped(v); setBad(false); }} onSubmitEditing={open} accessibilityLabel={words.addressTitle}
        placeholder="https://" placeholderTextColor={look.weak} autoCapitalize="none" autoCorrect={false} keyboardType="url" returnKeyType="go"
        style={[styles.field, { color: look.text, borderColor: look.line }]} />
      <Press look={look} main label={words.addressOpen} onPress={open} />
    </Screen>
  );
}

export function SignInScreen({ look, words, server, chosen, onOpen, onAddress }: {
  look: Look; words: Words; server: string; chosen: boolean; onOpen: () => void; onAddress: () => void;
}) {
  return (
    <Screen look={look} title={chosen ? words.signedOutTitle : words.signInTitle} line={`${words.signInLine}\n${server}`}>
      <Press look={look} main label={words.signInOpen} onPress={onOpen} />
      <Press look={look} label={words.changeAddress} onPress={onAddress} />
    </Screen>
  );
}

export function OfflineScreen({ look, words, server, onRetry, onAddress }: {
  look: Look; words: Words; server: string; onRetry: () => void; onAddress: () => void;
}) {
  return (
    <Screen look={look} title={words.offlineTitle} line={`${words.offlineLine}\n${server}`}>
      <Press look={look} main label={words.retry} onPress={onRetry} />
      <Press look={look} label={words.changeAddress} onPress={onAddress} />
    </Screen>
  );
}

const styles = StyleSheet.create({
  screen: { alignItems: "center", justifyContent: "center", padding: 24, gap: 12 },
  title: { fontSize: 20, fontWeight: "600", textAlign: "center" },
  line: { fontSize: 15, lineHeight: 22, textAlign: "center" },
  field: { alignSelf: "stretch", maxWidth: 480, borderWidth: 1, borderRadius: 8, paddingHorizontal: 12, paddingVertical: 10, fontSize: 16 },
  press: { minHeight: 48, minWidth: 200, borderRadius: 8, alignItems: "center", justifyContent: "center", paddingHorizontal: 20 },
  pressText: { fontSize: 16, fontWeight: "500" },
});
