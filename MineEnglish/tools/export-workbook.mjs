import fs from "node:fs/promises";
import path from "node:path";
import { SpreadsheetFile, Workbook } from "@oai/artifact-tool";

const [jsonPath, outputPath, previewFolder, creditsPath] = process.argv.slice(2);
const rows = JSON.parse(await fs.readFile(jsonPath, "utf8"));
const workbook = Workbook.create();
const sheet = workbook.worksheets.add("完整词库");
const credits = workbook.worksheets.add("来源与许可");
const headers = [
  "词条 ID", "英文词条", "中文释义", "分类", "场景", "音标", "词性", "英文例句",
  "例句中译", "常用搭配", "用法备注", "难度", "优先级",
];
const fields = [
  "id", "word", "meaning", "category", "subcategory", "phonetic", "part_of_speech", "example",
  "example_cn", "collocations", "notes", "difficulty", "priority",
];
const values = rows.map((row) => fields.map((field) =>
  field === "collocations" ? row[field].join(" · ") : row[field]));
const last = 4 + values.length;
sheet.showGridLines = false;
sheet.tabColor = "#244039";
sheet.getRange("A1:M" + last).format.font.name = "Microsoft YaHei";
sheet.getRange("A2").values = [["矿山工程英语完整词库"]];
sheet.getRange("A2").format.font.size = 15;
sheet.getRange("A2").format.font.bold = true;
sheet.getRange("A2").format.font.color = "#1C2D28";
sheet.getRange("A2:M2").format.rowHeight = 29;
sheet.getRange("A3").values = [[`${rows.length} 条词汇及短句。优先级 1 为首次学习优先项。请保留词条 ID。`]];
sheet.getRange("A3").format.font.color = "#566258";
sheet.getRange("A3:M3").format.rowHeight = 24;
sheet.getRange("A4:M4").values = [headers];
sheet.getRange(`A5:M${last}`).values = values;
const table = sheet.tables.add(`A4:M${last}`, true, "MineEnglishLexicon");
table.style = "TableStyleLight9";
const header = sheet.getRange("A4:M4");
header.format.fill = "#244039";
header.format.font.color = "#FFFFFF";
header.format.font.bold = true;
header.format.font.size = 10;
header.format.verticalAlignment = "center";
header.format.rowHeight = 30;
const body = sheet.getRange(`A5:M${last}`);
body.format.rowHeight = 43;
body.format.verticalAlignment = "center";
body.format.font.color = "#1C2D28";
body.format.font.size = 10;
body.format.wrapText = true;
const widths = [175, 250, 238, 170, 210, 250, 105, 360, 320, 312, 320, 73, 75];
widths.forEach((columnWidthPx, i) => {
  sheet.getRangeByIndexes(3, i, values.length + 1, 1).format.columnWidthPx = columnWidthPx;
});
sheet.getRange(`L5:M${last}`).format.horizontalAlignment = "right";
sheet.getRange(`L5:M${last}`).setNumberFormat("0");
sheet.freezePanes.freezeRows(4);

const sourceLines = (await fs.readFile(creditsPath, "utf8")).trimEnd().split(/\r?\n/);
const sourceRange = credits.getRange("A1:A" + sourceLines.length);
sourceRange.values = sourceLines.map((line) => [line]);
credits.showGridLines = false;
sourceRange.format.font.name = "Microsoft YaHei";
sourceRange.format.font.size = 10;
sourceRange.format.columnWidthPx = 1000;
sourceRange.format.verticalAlignment = "center";
sourceRange.format.wrapText = true;
sourceRange.format.rowHeight = 23;
credits.getRange("A1").format.font.bold = true;
credits.getRange("A1").format.font.size = 15;
credits.getRange("A1").format.font.color = "#1C2D28";
credits.getRange("A1").format.rowHeight = 29;
for (const [i, line] of sourceLines.entries()) {
  if (line.length > 82) credits.getRange("A" + (i + 1)).format.rowHeight = 50;
}

workbook.recalculate();
for (const [i, label] of [[0, "first"], [Math.floor(rows.length / 2), "middle"], [rows.length - 1, "last"]]) {
  const lookup = sheet.getRange(`A${i + 5}:M${i + 5}`).values[0];
  if (JSON.stringify(lookup) !== JSON.stringify(values[i])) throw new Error(`Mismatch in the ${label} row`);
}
const check = await workbook.inspect({ kind: "table", range: "完整词库!A4:E6", tableMaxRows: 3, tableMaxCols: 5 });
console.log(check.ndjson);
await fs.mkdir(previewFolder, { recursive: true });
for (const [range, label] of [["A1:G11", "entries"], ["H4:M11", "examples"]]) {
  const preview = await workbook.render({ sheetName: "完整词库", range, format: "png", scale: 1 });
  await fs.writeFile(path.join(previewFolder, label + ".png"), new Uint8Array(await preview.arrayBuffer()));
}
const sample = await workbook.render({ sheetName: "来源与许可", range: "A1:A20", format: "png", scale: 1 });
await fs.writeFile(path.join(previewFolder, "sources.png"), new Uint8Array(await sample.arrayBuffer()));
const output = await SpreadsheetFile.exportXlsx(workbook);
await output.save(outputPath);
