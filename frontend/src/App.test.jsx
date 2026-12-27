import { fireEvent, render, screen, waitFor } from "@testing-library/react";
import { MemoryRouter } from "react-router-dom";
import { beforeEach, describe, expect, it, vi } from "vitest";

import App from "./App";
import { AuthProvider, useAuth } from "./context/AuthContext";
import { ThemeProvider } from "./context/ThemeContext";
import { ToastProvider } from "./context/ToastContext";
import { api } from "./services/api";

vi.mock("./services/api", () => ({
  api: {
    get: vi.fn().mockRejectedValue(new Error("No active session")),
    post: vi.fn().mockRejectedValue(new Error("No active session"))
  },
  csrfConfig: vi.fn(async (config) => config || {}),
  setAccessToken: vi.fn(),
  setRefreshHandler: vi.fn(),
  setUnauthorizedHandler: vi.fn(),
  apiErrorMessage: () => "Something went wrong.",
  fieldErrors: () => ({})
}));

function renderApp(path) {
  return render(
    <MemoryRouter initialEntries={[path]}>
      <ThemeProvider>
        <ToastProvider>
          <AuthProvider>
            <App />
          </AuthProvider>
        </ToastProvider>
      </ThemeProvider>
    </MemoryRouter>
  );
}

function RefreshProbe() {
  const { refresh, status } = useAuth();

  return (
    <>
      <button type="button" onClick={() => void Promise.all([refresh(), refresh()])}>
        Refresh twice
      </button>
      <span>{status}</span>
    </>
  );
}

describe("App routing", () => {
  beforeEach(() => {
    localStorage.clear();
  });

  it("renders the login page for guests", async () => {
    renderApp("/login");

    expect(
      await screen.findByRole("heading", { name: /welcome back/i })
    ).toBeInTheDocument();
    expect(screen.getByLabelText(/email address/i)).toBeInTheDocument();
    expect(screen.getByRole("button", { name: /sign in/i })).toBeInTheDocument();
  });

  it("redirects protected routes to login when unauthenticated", async () => {
    renderApp("/dashboard");

    await waitFor(() => {
      expect(
        screen.getByRole("heading", { name: /welcome back/i })
      ).toBeInTheDocument();
    });
  });

  it("shows the not found page for unknown routes", async () => {
    renderApp("/does-not-exist");

    expect(
      await screen.findByRole("heading", { name: /this page does not exist/i })
    ).toBeInTheDocument();
  });

  it("shares one in-flight refresh request across concurrent callers", async () => {
    let resolveRefresh;
    const pendingRefresh = new Promise((resolve) => {
      resolveRefresh = resolve;
    });
    api.post
      .mockReset()
      .mockRejectedValueOnce(new Error("No active session"))
      .mockReturnValue(pendingRefresh);

    render(
      <ThemeProvider>
        <ToastProvider>
          <AuthProvider>
            <RefreshProbe />
          </AuthProvider>
        </ToastProvider>
      </ThemeProvider>
    );

    await waitFor(() => expect(api.post).toHaveBeenCalledTimes(1));
    fireEvent.click(screen.getByRole("button", { name: "Refresh twice" }));
    await waitFor(() => expect(api.post).toHaveBeenCalledTimes(2));

    resolveRefresh({
      data: {
        accessToken: "test-access-token",
        user: { id: 1, role: "USER" }
      }
    });

    expect(await screen.findByText("authenticated")).toBeInTheDocument();
    expect(api.post).toHaveBeenCalledTimes(2);
  });
});
