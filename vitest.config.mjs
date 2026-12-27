import path from "node:path";
import { fileURLToPath } from "node:url";
import Handlebars from "handlebars";
import { defineConfig } from "vitest/config";

const __dirname = path.dirname(fileURLToPath(import.meta.url));

const helpers = path.resolve(__dirname, "src/main/js/handlebars-helpers");

// Does what handlebars-loader does in the webpack build
const handlebarsTemplates = {
  name: "handlebars-templates",
  transform(source, id) {
    if (!id.endsWith(".hbs")) {
      return null;
    }
    return `
      import Handlebars from "handlebars";
      import id from "${helpers}/id.js";
      Handlebars.registerHelper("id", id);
      export default Handlebars.template(${Handlebars.precompile(source)});
    `;
  },
};

export default defineConfig({
  plugins: [handlebarsTemplates],
  resolve: {
    alias: {
      handlebars: "handlebars/runtime",
      "@": path.resolve(__dirname, "src/main/js"),
    },
  },
  test: {
    environment: "jsdom",
    include: ["src/test/js/**/*.test.js"],
    // published by the Jenkinsfile; kept out of */target/surefire-reports so
    // that Launchable does not try to parse it as Maven output
    reporters: ["default", "junit"],
    outputFile: { junit: "target/vitest-reports/junit.xml" },
  },
});
