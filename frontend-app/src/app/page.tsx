import Image from "next/image";
import ClaudeTestPanel from "../components/ClaudeTestPanel";
import styles from "./page.module.css";

export default function Home() {
  return (
    <div className={styles.container}>
      <main className={styles.hero}>
        <div className={styles.glassCard}>
          <div className={styles.content}>
            <h1 className={styles.title}>Drive the Future</h1>
            <p className={styles.subtitle}>
              Experience unparalleled performance and aesthetics in a hyper-realistic modern sports car.
            </p>
            
            <div className={styles.buttonGroup}>
              <button id="test-drive-btn" type="button" className={styles.primaryBtn}>
                Test Drive
              </button>
              <button id="configure-btn" type="button" className={styles.secondaryBtn}>
                Configure
              </button>
            </div>

            <ClaudeTestPanel />
          </div>
          
          <div className={styles.imageWrapper}>
            <Image
              src="/car.jpg"
              alt="Premium Sports Car"
              width={800}
              height={450}
              className={styles.carImage}
              priority
            />
          </div>
        </div>
      </main>
    </div>
  );
}
