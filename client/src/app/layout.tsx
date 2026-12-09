import { useLocation } from "react-router-dom";
import { Suspense } from "react";
import { Providers } from "@/components/providers";
import { SetupGuard } from "@/components/setup-guard";
import { Sidebar } from "@/components/layout/sidebar";
import { MobileNav } from "@/components/layout/mobile-nav";
import { PlayerBar } from "@/components/layout/player-bar";
import { SwipeableFooter } from "@/components/layout/swipeable-footer";
import { QueueSidebar } from "@/components/queue/queue";
import { MobileQueueSheet } from "@/components/queue/mobile-queue-sheet";
import { FullscreenPlayer } from "@/components/player/fullscreen-player";
import { LidarrRemovalDialogHost } from "@/components/lidarr/lidarr-removal-dialog";
import { MainContent } from "@/components/layout/main-content";
import { ErrorBoundary } from "@/components/shared/error-boundary";
import { useStopScrollInertiaOnTap } from "@/lib/hooks/use-stop-scroll-inertia-on-tap";

export default function RootLayout({
  children,
}: Readonly<{
  children: React.ReactNode;
}>) {
  const { pathname } = useLocation();
  const isStandaloneRoute =
    pathname.startsWith("/login") || pathname === "/setup";

  // Cancel inertial scrolling on the first pointerdown so taps on controls
  // aren't lost stopping a coasting scroll on Android WebView.
  useStopScrollInertiaOnTap();

  return (
    <Providers>
      <SetupGuard>
        {isStandaloneRoute ? (
          <Suspense>{children}</Suspense>
        ) : (
          <div className="h-dvh flex flex-col">
            {/* Main container - takes up all space except footer */}
            <div className="flex flex-1 min-h-0">
              {/* Sidebar - hidden on mobile, spans full height of main container */}
              <Sidebar />

              {/* Main content area - uses MainContent wrapper for responsive margins */}
              <MainContent>
                <ErrorBoundary>
                  <Suspense>{children}</Suspense>
                </ErrorBoundary>
              </MainContent>

              {/* Queue sidebar - desktop only, fixed right side, spans full height of main container */}
              <QueueSidebar />

              {/* Queue panel - mobile/tablet sheet that slides from right */}
              <MobileQueueSheet />
            </div>

            {/* Footer section - player bar and mobile nav */}
            {/* Wrapped in SwipeableFooter to enable swipe-up to fullscreen on mobile */}
            <SwipeableFooter>
              {/* Player bar */}
              <PlayerBar />

              {/* Mobile navigation - only on mobile */}
              <div className="lg:hidden">
                <MobileNav />
              </div>
            </SwipeableFooter>

            {/* Fullscreen player - modal overlay */}
            <FullscreenPlayer />
            <LidarrRemovalDialogHost />
          </div>
        )}
      </SetupGuard>
    </Providers>
  );
}
