import { API_BASE_URLS } from './config';

let active = API_BASE_URLS[0] ?? '';

/** The address that served the last sign-in; every later call of the session uses it. */
export const getBaseUrl = () => active;
export const setBaseUrl = (baseUrl: string) => {
  active = baseUrl;
};
