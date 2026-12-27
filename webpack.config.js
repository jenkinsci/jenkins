const path = require("path");
const MiniCSSExtractPlugin = require("mini-css-extract-plugin");
const CssMinimizerPlugin = require("css-minimizer-webpack-plugin");
const RemoveEmptyScriptsPlugin = require("webpack-remove-empty-scripts");
const { CleanWebpackPlugin: CleanPlugin } = require("clean-webpack-plugin");
const { promisify } = require("util");
const { Compilation, sources } = require("webpack");

const legacyScripts = ["behavior.js", "hudson-behavior.js", "sortable.js"].map(
  (file) => path.join(__dirname, "war/src/main/webapp/scripts", file),
);

// Joins these files as plain scripts rather than modules, so plugins can keep calling their functions and variables directly
class LegacyScriptsPlugin {
  apply(compiler) {
    compiler.hooks.thisCompilation.tap("LegacyScriptsPlugin", (compilation) => {
      const readFile = promisify(
        compiler.inputFileSystem.readFile.bind(compiler.inputFileSystem),
      );
      compilation.hooks.processAssets.tapPromise(
        {
          name: "LegacyScriptsPlugin",
          stage: Compilation.PROCESS_ASSETS_STAGE_ADDITIONAL,
        },
        async () => {
          const contents = await Promise.all(
            legacyScripts.map((file) => readFile(file)),
          );
          const source = new sources.ConcatSource();
          legacyScripts.forEach((file, i) => {
            compilation.fileDependencies.add(file);
            source.add(
              new sources.OriginalSource(
                contents[i].toString("utf8"),
                path.relative(__dirname, file),
              ),
            );
            source.add(";\n");
          });
          compilation.emitAsset("legacy.js", source);
        },
      );
    });
  }
}

module.exports = (env, argv) => ({
  mode: "development",
  entry: {
    pluginSetupWizard: [
      path.join(__dirname, "src/main/js/pluginSetupWizard.js"),
      path.join(__dirname, "src/main/scss/pluginSetupWizard.scss"),
    ],
    "plugin-manager-ui": [
      path.join(__dirname, "src/main/js/plugin-manager-ui.js"),
    ],
    "add-item": [
      path.join(__dirname, "src/main/js/add-item.js"),
      path.join(__dirname, "src/main/js/add-item.scss"),
    ],
    "pages/computer-set": [
      path.join(__dirname, "src/main/js/pages/computer-set"),
    ],
    "pages/dashboard": [path.join(__dirname, "src/main/js/pages/dashboard")],
    "pages/queue": [
      path.join(__dirname, "src/main/js/pages/queue/index.js"),
      path.join(__dirname, "src/main/js/pages/queue/index.scss"),
    ],
    "pages/dashboard/home": [
      path.join(__dirname, "src/main/js/pages/dashboard/home.js"),
    ],
    "pages/manage-jenkins/system-information": [
      path.join(
        __dirname,
        "src/main/js/pages/manage-jenkins/system-information",
      ),
    ],
    app: [path.join(__dirname, "src/main/js/app.js")],
    header: [path.join(__dirname, "src/main/js/components/header/index.js")],
    "pages/cloud-set": [
      path.join(__dirname, "src/main/js/pages/cloud-set/index.js"),
      path.join(__dirname, "src/main/js/pages/cloud-set/index.scss"),
    ],
    "pages/manage-jenkins": [
      path.join(__dirname, "src/main/js/pages/manage-jenkins"),
    ],
    "pages/register": [path.join(__dirname, "src/main/js/pages/register")],
    "keyboard-shortcuts": [
      path.join(__dirname, "src/main/js/keyboard-shortcuts.js"),
    ],
    "sortable-drag-drop": [
      path.join(__dirname, "src/main/js/sortable-drag-drop.js"),
    ],
    "section-to-sidebar-items": [
      path.join(__dirname, "src/main/js/section-to-sidebar-items.js"),
    ],
    "section-to-tabs": [path.join(__dirname, "src/main/js/section-to-tabs.js")],
    "components/row-selection-controller": [
      path.join(__dirname, "src/main/js/components/row-selection-controller"),
    ],
    "pages/project/builds-card": [
      path.join(__dirname, "src/main/js/pages/project/builds-card.js"),
    ],
    "pages/project/builds-card-new": [
      path.join(__dirname, "src/main/js/pages/project/builds-card-new.js"),
    ],
    "pages/shared/build-scheduled": [
      path.join(__dirname, "src/main/js/pages/shared/build-scheduled.js"),
    ],
    "pages/run/artifacts": [
      path.join(__dirname, "src/main/js/pages/run/artifacts.js"),
      path.join(__dirname, "src/main/js/pages/run/artifacts.scss"),
    ],
    "pages/project/build": [
      path.join(__dirname, "src/main/js/pages/project/build.js"),
    ],
    "simple-page": [path.join(__dirname, "src/main/scss/simple-page.scss")],
    styles: [path.join(__dirname, "src/main/scss/styles.scss")],
  },
  output: {
    path: path.join(__dirname, "war/src/main/webapp/jsbundles"),
  },
  devtool:
    argv.mode === "production"
      ? "source-map"
      : "inline-cheap-module-source-map",
  plugins: [
    new RemoveEmptyScriptsPlugin({}),
    new MiniCSSExtractPlugin({
      filename: "[name].css",
    }),
    // Clean all assets within the specified output.
    // It will not clean copied fonts
    new CleanPlugin(),
    new LegacyScriptsPlugin(),
  ],
  module: {
    rules: [
      {
        test: /\.(css|scss)$/,
        use: [
          "style-loader",
          {
            loader: MiniCSSExtractPlugin.loader,
            options: {
              esModule: false,
            },
          },
          {
            loader: "css-loader",
            options: {
              sourceMap: true,
              // ignore the URLS on the base styles and mask images as they are picked
              // from the war/src/main/webapp/images dir
              url: {
                filter: (url, resourcePath) => {
                  return (
                    !resourcePath.includes("styles.scss") &&
                    !url.includes("../images/svgs/")
                  );
                },
              },
            },
          },
          {
            loader: "postcss-loader",
            options: {
              sourceMap: true,
            },
          },
          {
            loader: "sass-loader",
            options: {
              sourceMap: true,
            },
          },
        ],
      },
      {
        test: /\.(woff(2)?|ttf|eot|svg)(\?v=\d+\.\d+\.\d+)?$/,
        type: "asset/resource",
        generator: {
          filename: "fonts/[name].[ext]",
        },
      },
      {
        test: /\.hbs$/,
        loader: "handlebars-loader",
        options: {
          // The preferred option for adding handlebars helpers is putting them
          // inside this helpers directory
          helperDirs: path.join(__dirname, "src/main/js/handlebars-helpers"),
          precompileOptions: {
            knownHelpersOnly: false,
            // Helpers registered with Handlebars.registerHelper must be listed so that
            // handlebars-loader will expect them when compiling the templates.
            // This helpers cannot be moved to the helpers directory because they are closures
            knownHelpers: [
              "pluginCountForCategory",
              "totalPluginCount",
              "inSelectedPlugins",
              "dependencyCount",
              "eachDependency",
              "ifVisibleDependency",
            ],
          },
        },
      },
      {
        test: /\.js$/,
        exclude: /node_modules/,
        loader: "babel-loader",
      },
    ],
  },
  optimization: {
    // TODO HtmlUnit 5.6.0+ fails to parse minified bundles: https://github.com/mozilla/rhino/issues/2622
    minimize: false,
    splitChunks: {
      chunks: "async",
      cacheGroups: {
        commons: {
          test: /[\\/]node_modules[\\/](?!(jquery|handlebars)[\\/])/,
          name: "vendors",
          chunks: "all",
        },
      },
    },
    minimizer: [
      "...",
      new CssMinimizerPlugin({
        minimizerOptions: {
          preset: [
            "default",
            {
              svgo: { exclude: true },
            },
          ],
        },
      }),
    ],
  },
  resolve: {
    alias: {
      "@": path.resolve(__dirname, "src/main/js"),
      // Needed to be able to register helpers at runtime
      handlebars: "handlebars/runtime",
    },
  },
});
