import { useEffect, useState } from "react";
import { Keyboard, Platform } from "react-native";

/**
 * How much of the screen's bottom the keyboard takes, 0 while it is away. Android draws the app behind its bars and reports the
 * keyboard without the bar below it; iOS reports the whole.
 */
export function useKeyboardHeight(bottomInset: number): number {
  const [height, setHeight] = useState(0);
  useEffect(() => {
    const ios = Platform.OS === "ios";
    const shown = Keyboard.addListener(ios ? "keyboardWillShow" : "keyboardDidShow", (e) => setHeight(e.endCoordinates.height));
    const hidden = Keyboard.addListener(ios ? "keyboardWillHide" : "keyboardDidHide", () => setHeight(0));
    return () => { shown.remove(); hidden.remove(); };
  }, []);
  return height === 0 ? 0 : Platform.OS === "ios" ? height : height + bottomInset;
}
