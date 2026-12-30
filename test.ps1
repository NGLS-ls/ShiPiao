$ErrorActionPreference='Stop'
Set-Location $PSScriptRoot
$src='app/src/main/java/app/shipiao/autobk'
Get-ChildItem app/src/main/assets/*.js | ForEach-Object { node --check $_.FullName; if ($LASTEXITCODE) {throw 'JS syntax'} }
node tests/book.cjs
if($LASTEXITCODE){throw 'ledger tests'}
javac -encoding UTF-8 -d build/check $src/ParsedRecord.java $src/RuleEngine.java $src/BillImageParser.java $src/CapturePolicy.java $src/BillTrigger.java $src/PaySuccessGate.java $src/WechatBillRoute.java $src/CaptureEvent.java $src/PacketTiming.java $src/MiniJson.java $src/LedgerCodec.java $src/DedupCache.java app/src/main/java/app/shipiao/RelayHubUpdateCore.java app/src/test/java/AutobkUnitTest.java app/src/test/java/RelayHubUpdaterTest.java tests/MockPayments.java tests/ReviewProbe.java tests/PacketPointTest.java tests/BillTriggerTest.java
if($LASTEXITCODE){throw 'compile'}
java -ea -cp build/check AutobkUnitTest
if($LASTEXITCODE){throw 'unit tests'}
java -ea -cp build/check RelayHubUpdaterTest
if($LASTEXITCODE){throw 'updater tests'}
java -ea -cp build/check MockPayments
if($LASTEXITCODE){throw 'payments'}
node tests/assistant.cjs
if($LASTEXITCODE){throw 'assistant tests'}
java -ea -cp build/check ReviewProbe
if($LASTEXITCODE){throw 'review regressions'}
java -ea -cp build/check app.shipiao.autobk.PacketPointTest
if($LASTEXITCODE){throw 'packet OCR recovery'}
node tests/regressions.cjs
if($LASTEXITCODE){throw 'UI regressions'}
java -ea -cp build/check app.shipiao.autobk.BillTriggerTest
if($LASTEXITCODE){throw 'bill trigger tests'}
