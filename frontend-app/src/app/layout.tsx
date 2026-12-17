import type { Metadata } from "next";
import { Geist, Geist_Mono } from "next/font/google";
import Script from "next/script";
import "./globals.css";

const geistSans = Geist({
  variable: "--font-geist-sans",
  subsets: ["latin"],
});

const geistMono = Geist_Mono({
  variable: "--font-geist-mono",
  subsets: ["latin"],
});

export const metadata: Metadata = {
  title: "Drive the Future | Sports Car & Claude AI Co-Pilot",
  description:
    "Experience a futuristic sports car showcase powered by Next.js and a Spring Boot Claude AI backend.",
};

export default function RootLayout({
  children,
}: Readonly<{
  children: React.ReactNode;
}>) {
  return (
    <html lang="en" className={`${geistSans.variable} ${geistMono.variable}`} suppressHydrationWarning>
      <body suppressHydrationWarning>
        <Script id="strip-extension-hydration-attrs" strategy="beforeInteractive">
          {`(function(){var attr="bis_skin_checked";function clean(root){var nodes=root.querySelectorAll("["+attr+"]");for(var i=0;i<nodes.length;i++){nodes[i].removeAttribute(attr);}}clean(document);var count=0;var obs=new MutationObserver(function(mutations){for(var i=0;i<mutations.length;i++){var t=mutations[i].target;if(t&&t.nodeType===1&&t.hasAttribute(attr)){t.removeAttribute(attr);if(++count>2000){obs.disconnect();return;}}}});obs.observe(document.documentElement,{attributes:true,attributeFilter:[attr],subtree:true});var stop=function(){setTimeout(function(){obs.disconnect();},500);};if(document.readyState==="complete"){stop();}else{window.addEventListener("load",stop,{once:true});}setTimeout(function(){obs.disconnect();},5000);})();`}
        </Script>
        {children}
      </body>
    </html>
  );
}
