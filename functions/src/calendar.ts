export const checkInDay = (now: number) => Math.floor((now + 330 * 60_000) / 86_400_000);
