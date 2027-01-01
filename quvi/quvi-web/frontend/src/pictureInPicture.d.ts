// Chrome's own, not in TypeScript's DOM yet — https://wicg.github.io/document-picture-in-picture/
interface DocumentPictureInPicture {
  requestWindow(options?: { width?: number; height?: number }): Promise<Window>;
}

interface Window {
  readonly documentPictureInPicture?: DocumentPictureInPicture;
}
