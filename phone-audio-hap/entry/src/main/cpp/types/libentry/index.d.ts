export const startStream: (port?: number) => boolean;
export const stopStream: () => void;
export const isStreaming: () => boolean;
export const onCaptureConsent: (cb: () => void) => void;
export const onStreamClosed: (cb: () => void) => void;
