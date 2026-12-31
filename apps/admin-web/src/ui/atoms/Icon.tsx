import type { SVGProps } from 'react';

/** Single icon set: 24px grid, 1.75 stroke, inherits currentColor. Add an icon by adding a path here. */
const PATHS = {
  home: 'M3 11.5 12 4l9 7.5M5.5 10v9.5h13V10M10 19.5v-5h4v5',
  users: 'M16 19v-1.5a3.5 3.5 0 0 0-3.5-3.5h-3A3.5 3.5 0 0 0 6 17.5V19M11 11a3 3 0 1 0 0-6 3 3 0 0 0 0 6ZM18 14.2a3 3 0 0 1 2 2.8V19M16 5.3a3 3 0 0 1 0 5.4',
  works: 'M4 20V9l8-5 8 5v11M4 20h16M9 20v-6h6v6M3 9h18',
  budget: 'M12 3v18M16.5 7.5c0-1.700-2-3-4.500-3s-4.500 1.300-4.500 3 2 2.700 4.500 3.500 4.500 1.800 4.500 3.500-2 3-4.500 3-4.500-1.300-4.500-3',
  incidents: 'M12 4 2.8 19.5h18.4L12 4ZM12 10v4.5M12 17v.01',
  communication: 'M4 6.5A2.5 2.5 0 0 1 6.5 4h11A2.5 2.5 0 0 1 20 6.5v7a2.5 2.5 0 0 1-2.5 2.5H11l-4.5 4v-4h0A2.5 2.5 0 0 1 4 13.5v-7ZM8 8.5h8M8 12h5',
  voting: 'M5 13h14v6H5zM8 13V9.5l4-3 4 3V13M10 16h4',
  news: 'M5 4.5h11a1.5 1.5 0 0 1 1.5 1.5v13.500H7A2 2 0 0 1 5 17.500V4.500ZM17.500 8.500H20v9a2 2 0 0 1-2 2M8.500 8h5M8.500 11.500h5M8.500 15h3',
  menu: 'M4 7h16M4 12h16M4 17h16',
  close: 'M6 6l12 12M18 6 6 18',
  settings: 'M12 15.5a3.5 3.5 0 1 0 0-7 3.5 3.5 0 0 0 0 7ZM19.4 13.5a7.7 7.7 0 0 0 0-3l1.9-1.5-1.9-3.3-2.3.9a7.6 7.6 0 0 0-2.6-1.5L14.2 3h-3.8l-.3 2.1a7.6 7.6 0 0 0-2.6 1.5l-2.3-.9L3.3 9l1.9 1.5a7.7 7.7 0 0 0 0 3L3.3 15l1.9 3.3 2.3-.9a7.6 7.6 0 0 0 2.6 1.5l.3 2.1h3.8l.3-2.1a7.6 7.6 0 0 0 2.6-1.5l2.3.9 1.9-3.3-1.9-1.5Z',
  logout: 'M14 4h4.5A1.5 1.5 0 0 1 20 5.5v13a1.5 1.5 0 0 1-1.5 1.5H14M10 16l-4-4 4-4M6 12h10',
  sun: 'M12 16a4 4 0 1 0 0-8 4 4 0 0 0 0 8ZM12 2.5v2M12 19.5v2M4.6 4.6l1.4 1.4M18 18l1.4 1.4M2.5 12h2M19.5 12h2M4.6 19.4 6 18M18 6l1.4-1.4',
  moon: 'M20 14.5A8 8 0 0 1 9.5 4 8 8 0 1 0 20 14.5Z',
  system: 'M4 5.5h16v10H4zM9 19.5h6M12 15.5v4',
  bell: 'M6 16.5V11a6 6 0 1 1 12 0v5.5l1.5 2h-15l1.5-2ZM10 20.5a2 2 0 0 0 4 0',
  send: 'M21 3 10.5 13.5M21 3l-6.5 18-4-7.5L3 9.5 21 3Z',
  'arrow-up': 'M12 19V5M6 11l6-6 6 6',
  'arrow-down': 'M12 5v14M6 13l6 6 6-6',
  trash: 'M5 7h14M10 7V4.500h4V7M7 7l.8 12.500h8.400L17 7M10 11v5M14 11v5',
  plus: 'M12 5v14M5 12h14',
  check: 'm5 12.5 4.5 4.5L19 7.5',
  language: 'M4 6h9M8.5 4v2M6 6c.4 3.2 2.600 5.700 5.500 7M11.500 6c-.5 3.500-3 6.300-6.500 7.700M13 20l4-9.500 4 9.500M14.500 17h5',
} as const;

export type IconName = keyof typeof PATHS;

export function Icon({ name, size = 20, ...rest }: { name: IconName; size?: number } & SVGProps<SVGSVGElement>) {
  return (
    <svg
      width={size}
      height={size}
      viewBox="0 0 24 24"
      fill="none"
      stroke="currentColor"
      strokeWidth="1.75"
      strokeLinecap="round"
      strokeLinejoin="round"
      aria-hidden="true"
      focusable="false"
      style={{ flexShrink: 0 }}
      {...rest}
    >
      <path d={PATHS[name]} />
    </svg>
  );
}
