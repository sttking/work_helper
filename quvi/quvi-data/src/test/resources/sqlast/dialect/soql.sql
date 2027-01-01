-- Salesforce SOQL — 부모 없는 전용 방언. 예문은 Salesforce 의 공개 SOQL 레퍼런스(SOQL and SOSL Reference)에서 왔다.
--
-- 표시 없음  읽히고, 다시 써서 다시 읽어도 같은 트리다.
-- `!`        아직 못 읽는다. 게이트가 거절하므로 정직한 실패다. 읽히기 시작하면 표시를 지운다.
-- `?`        읽히지만 상류와 다르게 읽는다. 아무 신호가 없으므로 이쪽이 더 나쁘다.
--
-- 한 줄 = 한 질의. 세미콜론 없음.
--
-- 받지 않는 것(이 파일에 없다): TYPEOF · USING SCOPE · FOR VIEW/REFERENCE/UPDATE · WITH DATA CATEGORY ·
-- 별칭 표기 `FROM Contact c, c.Account a`.

SELECT Id, Name, BillingCity FROM Account
SELECT Id FROM Contact WHERE Name LIKE 'A%' AND MailingCity = 'California'
SELECT Name FROM Account ORDER BY Name DESC NULLS LAST
SELECT Name FROM Account WHERE Industry = 'media' ORDER BY BillingPostalCode ASC NULLS LAST LIMIT 125
SELECT Name, Id FROM Merchandise__c ORDER BY Name LIMIT 20 OFFSET 100
SELECT COUNT() FROM Contact
SELECT COUNT() FROM Account WHERE Name LIKE 'a%'
SELECT LeadSource, COUNT(Name) FROM Lead GROUP BY LeadSource
SELECT Name, COUNT(Id) FROM Account GROUP BY Name HAVING COUNT(Id) > 1
SELECT LeadSource, COUNT(Name) cnt FROM Lead GROUP BY ROLLUP(LeadSource)
SELECT Name, MAX(Amount) max FROM Opportunity GROUP BY Name
SELECT AVG(Amount) avgAmount, MIN(CloseDate) firstClose FROM Opportunity
SELECT COUNT_DISTINCT(Company) FROM Lead
SELECT CALENDAR_YEAR(CreatedDate), SUM(Amount) FROM Opportunity GROUP BY CALENDAR_YEAR(CreatedDate)
SELECT HOUR_IN_DAY(convertTimezone(CreatedDate)), SUM(Amount) FROM Opportunity GROUP BY HOUR_IN_DAY(convertTimezone(CreatedDate))
SELECT Contact.FirstName, Contact.Account.Name FROM Contact
SELECT Id, Name, Account.Name FROM Contact WHERE Account.Industry = 'media'
SELECT Id, Account.Owner.Name FROM Contact WHERE Account.Owner.IsActive = true
SELECT Id FROM Contact WHERE Account.Owner.Profile.Name = 'System Administrator'
SELECT c.Id, c.Account.Owner.Manager.Manager.Name FROM Contact c WHERE c.Account.Owner.Manager.Name = 'Smith'
SELECT Id, Parent_Account__r.Name, Parent_Account__r.Region__c FROM Account__c
SELECT c.Name, c.Account.Name FROM Contact c WHERE c.LastName = 'Smith'
SELECT Name, (SELECT LastName FROM Contacts) FROM Account
SELECT Account.Name, (SELECT Contact.LastName FROM Account.Contacts) FROM Account
SELECT Id, Name FROM Account WHERE Id IN (SELECT AccountId FROM Opportunity WHERE StageName = 'Closed Lost')
SELECT Id FROM Account WHERE Id NOT IN (SELECT AccountId FROM Opportunity WHERE IsClosed = false)
SELECT Id FROM Account WHERE BillingState IN ('California', 'New York') ORDER BY Name ASC, CreatedDate DESC
SELECT Id FROM Case WHERE Contact.LastName = null
SELECT Id, Subject FROM Case WHERE Status != 'Closed' AND Priority = 'High'
SELECT Id, OrderNumber FROM Order WHERE EffectiveDate = THIS_MONTH
SELECT Id FROM Account WHERE (Name = 'A' OR Name = 'B') AND NOT Industry = 'Tech'
SELECT Id FROM Account WHERE CreatedDate > 2005-10-08T01:02:03Z
SELECT Id FROM Event WHERE ActivityDateTime >= 2024-01-01T00:00:00+09:00
SELECT Id FROM Event WHERE ActivityDateTime < 2024-01-01T00:00:00.000-08:00
SELECT Id FROM Opportunity WHERE CloseDate = 2023-12-31
SELECT Id FROM Opportunity WHERE CloseDate >= 2024-01-01 AND CloseDate < 2024-04-01
SELECT Id FROM Account WHERE CreatedDate = YESTERDAY
SELECT Id FROM Account WHERE CreatedDate = TODAY
SELECT Id FROM Opportunity WHERE CloseDate = NEXT_N_DAYS:15
SELECT Id FROM Account WHERE CreatedDate = LAST_N_DAYS:365
SELECT Id FROM Opportunity WHERE CloseDate > THIS_FISCAL_QUARTER
SELECT Id FROM Opportunity WHERE CloseDate = LAST_N_FISCAL_YEARS:2
SELECT Id FROM Opportunity WHERE CALENDAR_YEAR(CloseDate) = 2024 AND CALENDAR_MONTH(CloseDate) IN (1, 2, 3)
SELECT Id, MSP1__c FROM CustObj__c WHERE MSP1__c INCLUDES ('AAA;BBB', 'CCC')
SELECT Id FROM CustObj__c WHERE MSP1__c EXCLUDES ('AAA')
SELECT Id, Name FROM Account WHERE Name = 'Acme' WITH SECURITY_ENFORCED
SELECT Id, Name FROM Account WITH SECURITY_ENFORCED ORDER BY Name LIMIT 10
SELECT Id, Name FROM Account WHERE Industry = 'Energy' WITH USER_MODE
SELECT FIELDS(ALL) FROM Account LIMIT 200
SELECT FIELDS(STANDARD) FROM Account
SELECT Name, FIELDS(CUSTOM) FROM Account LIMIT 200
SELECT toLabel(Status) FROM Recruiting__c
SELECT Id, convertCurrency(AnnualRevenue) FROM Account
SELECT FORMAT(Amount) Amt FROM Opportunity
SELECT Name FROM Account WHERE Name LIKE 'Ac\%%'
SELECT Id FROM Account WHERE Name = 'O\'Brien'
SELECT Id FROM Account WHERE AnnualRevenue >= 1000000.50
SELECT Name FROM Account WHERE Id IN ('001xx000003DGb2AAG', '001xx000003DGb3AAG')
SELECT Name, DISTANCE(Location__c, GEOLOCATION(37.775, -122.418), 'mi') FROM Warehouse__c WHERE DISTANCE(Location__c, GEOLOCATION(37.775, -122.418), 'mi') < 20
