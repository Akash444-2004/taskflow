import { cn } from "../utils/format";

/**
 * Ben's mark: a bright green hourglass on a black rounded tile. Used in the
 * navigation, chat header, assistant avatars and empty state so the assistant
 * has one consistent identity everywhere in TaskFlow.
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
      <rect x="2" y="2" width="60" height="60" rx="16" fill="#0B0F0C" />
      <path
        d="M17 13h30l-11.5 17v4L47 51H17l11.5-17v-4L17 13Z"
        fill="#2EE66B"
        stroke="#0B0F0C"
        strokeWidth="2.5"
        strokeLinejoin="round"
      />
      <path d="M22 17h20l-7 10h-6l-7-10Z" fill="#0B0F0C" opacity="0.92" />
      <path d="M22.5 47h19l-6.5-9h-6l-6.5 9Z" fill="#0B0F0C" opacity="0.92" />
      <path
        d="M12 10h40M12 54h40"
        stroke="#0B0F0C"
        strokeWidth="4"
        strokeLinecap="round"
      />
    </svg>
  );
}
