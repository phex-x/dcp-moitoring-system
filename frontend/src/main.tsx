import { StrictMode } from "react";
import { createRoot } from "react-dom/client";
import { BrowserRouter } from "react-router-dom";
import { createTheme, CssBaseline, ThemeProvider } from "@mui/material";
import { AuthProvider } from "./shared/auth";
import App from "./App";
import "./styles.css";
const theme = createTheme({
  palette: {
    mode: "light",
    primary: { main: "#12634f", dark: "#0b4738" },
    success: { main: "#197550" },
    background: { default: "#f3f6f5", paper: "#ffffff" },
    text: { primary: "#172c27", secondary: "#64736e" },
    divider: "#dce5e1",
  },
  typography: {
    fontFamily:
      'Inter, -apple-system, BlinkMacSystemFont, "Segoe UI", Arial, sans-serif',
    h4: { fontSize: "1.85rem", fontWeight: 650, letterSpacing: "-.04em" },
    h6: { fontSize: "1.03rem", fontWeight: 650 },
    button: { textTransform: "none", fontWeight: 600 },
  },
  shape: { borderRadius: 9 },
  components: {
    MuiButton: { styleOverrides: { root: { minHeight: 36 } } },
    MuiPaper: { styleOverrides: { root: { backgroundImage: "none" } } },
  },
});
createRoot(document.getElementById("root")!).render(
  <StrictMode>
    <ThemeProvider theme={theme}>
      <CssBaseline />
      <BrowserRouter>
        <AuthProvider>
          <App />
        </AuthProvider>
      </BrowserRouter>
    </ThemeProvider>
  </StrictMode>,
);
