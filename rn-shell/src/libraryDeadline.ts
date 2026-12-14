const LIBRARY_DEADLINE_MS = 15_000;

export async function withLibraryDeadline<T>(request: Promise<T>, timeoutMs = LIBRARY_DEADLINE_MS): Promise<T> {
  let timer: ReturnType<typeof setTimeout> | undefined;
  try {
    return await Promise.race([
      request,
      new Promise<never>((_, reject) => {
        timer = setTimeout(() => reject(new Error('读取超时，请重试')), timeoutMs);
      }),
    ]);
  } finally {
    clearTimeout(timer);
  }
}
