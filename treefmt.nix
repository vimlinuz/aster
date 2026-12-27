{
  projectRootFile = "flake.nix";
  programs = {
    nixfmt.enable = true;
    ktfmt.enable = true;
    xmllint.enable = true;
    ruff-format.enable = true;
    prettier = {
      enable = true;
      includes = [ "*.md" ];
    };
    shfmt.enable = true;
  };
  settings = {
    formatter.ktfmt.options = [ "--kotlinlang-style" ];
    global.excludes = [
      "gradle/wrapper/*"
      "gradlew"
      "gradlew.bat"
      "flake.lock"
      ".gitignore"
      "LICENSE"
      "gradle.properties"
    ];
  };
}
