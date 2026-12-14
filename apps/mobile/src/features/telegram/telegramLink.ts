/** Only Telegram links are ever opened. */
export const isTelegramLink = (link: string) => /^(https:\/\/t\.me\/|tg:\/\/)/.test(link);
