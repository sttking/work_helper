/** `libheif-js` 가 형을 싣지 않는 것 가운데 이 화면이 쓰는 것. */
declare module 'libheif-js/libheif-wasm/libheif-bundle.mjs' {
  export interface HeifImage {
    is_primary(): boolean;
    /** 돌리기·자르기를 마친 크기. */
    get_width(): number;
    get_height(): number;
    /** `into` 를 RGBA 로 채워 그대로 돌려준다 — 그리지 못했으면 null. */
    display(into: ImageData, done: (out: ImageData | null) => void): void;
  }
  export default function libheif(): Promise<{ HeifDecoder: new () => { decode(file: Uint8Array): HeifImage[] } }>;
}
