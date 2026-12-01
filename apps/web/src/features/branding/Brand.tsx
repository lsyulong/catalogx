import styles from './branding.module.css';

export function Brand() {
  return (
    <span className={styles.brand}>
      <img src="/catalogx-mark.svg" alt="" width="44" height="44" />
      <span>
        Catalog<span className={styles.x}>X</span>
      </span>
    </span>
  );
}

export function DataPlatformGraphic() {
  return (
    <figure className={styles.platform}>
      <img
        src="/catalogx-data-platform.svg"
        alt="数据源经统一目录接入 SQL 分析"
        width="680"
        height="286"
      />
    </figure>
  );
}
