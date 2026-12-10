import styles from './Logo.module.css';

/** The only place that knows the logo file: swap the asset or its theme filter here (see themes.css). */
export const LOGO_SRC = '/brand/logo_SUMAK.jpeg';

export function Logo({ size = 40, decorative = false }: { size?: number; decorative?: boolean }) {
  return (
    <img className={styles.logo} src={LOGO_SRC} width={size} height={size} alt={decorative ? '' : 'SUMAK'} />
  );
}

/** Large, very faint logo behind the content; ignores pointer events and assistive technology. */
export function Watermark() {
  return (
    <div className={styles.watermark} aria-hidden="true">
      <img src={LOGO_SRC} alt="" />
    </div>
  );
}
