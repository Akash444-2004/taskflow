import { cn } from "../utils/format";

/**
 * Ben's original mark: a green-and-black alien-tech wristwatch inspired by the
 * classic "Omnitrix" idea, but drawn as our own design: a round black beacon
 * with a circular dial, side control studs, a segmented strap and a bright green
 * hourglass core. Used everywhere Ben appears in TaskFlow so the assistant has
 * one consistent identity.
 */
export default function BenLogo({ className }) {
  return (
    <svg
      viewBox="0 0 64 64"
      aria-hidden="true"
      focusable="false"
      className={cn("h-8 w-8 shrink-0", className)}
      fill="none"
    >
      {/* Watch strap */}
      <path d="M21.5 2h21l2.2 9H19.3l2.2-9Z" fill="#0B0F0C" />
      <path d="M19.3 53h25.4l-2.2 9h-21l-2.2-9Z" fill="#0B0F0C" />
      <rect x="22.5" y="5" width="19" height="3" rx="1.5" fill="#1F7A43" />
      <rect x="22.5" y="56" width="19" height="3" rx="1.5" fill="#1F7A43" />

      {/* Side control studs */}
      <rect x="2.5" y="28" width="6" height="8" rx="2.5" fill="#2EE66B" />
      <rect x="55.5" y="28" width="6" height="8" rx="2.5" fill="#2EE66B" />
      <rect x="4.5" y="30.5" width="2" height="3" rx="1" fill="#0B0F0C" />
      <rect x="57.5" y="30.5" width="2" height="3" rx="1" fill="#0B0F0C" />

      {/* Outer case and circular dial */}
      <circle cx="32" cy="32" r="24" fill="#0B0F0C" />
      <circle cx="32" cy="32" r="23" stroke="#2EE66B" strokeWidth="2" />
      <circle cx="32" cy="32" r="18.5" fill="#07110A" stroke="#1F7A43" strokeWidth="2.5" />

      {/* Dial ticks */}
      <path
        d="M32 14.5v3.2M32 46.3v3.2M14.5 32h3.2M46.3 32h3.2"
        stroke="#2EE66B"
        strokeWidth="1.6"
        strokeLinecap="round"
        opacity="0.75"
      />

      {/* Hourglass core */}
      <path
        d="M22.5 21h19l-7 10.2L41.5 43h-19l7-11.8L22.5 21Z"
        fill="#2EE66B"
        stroke="#0B0F0C"
        strokeWidth="1.6"
        strokeLinejoin="round"
      />
      <path d="M26 23.8h12l-4 5.6h-4l-4-5.6Z" fill="#0B0F0C" opacity="0.92" />
      <path d="M26.5 42.2h11l-4-5.6h-3l-4 5.6Z" fill="#0B0F0C" opacity="0.92" />

      {/* Core energy diamond */}
      <path d="M32 28.4l2.4 3.6-2.4 3.6-2.4-3.6 2.4-3.6Z" fill="#E9FFEF" />
    </svg>
  );
}
